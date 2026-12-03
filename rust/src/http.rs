use axum::{
    body::{Body, Bytes}, extract::State,
    http::{header, HeaderMap, Method, StatusCode, Uri},
    response::Response, Router,
};
use futures_util::StreamExt;
use std::{
    collections::{HashMap, hash_map::RandomState}, fs::File, io::{Seek, SeekFrom},
    hash::BuildHasher,
    sync::{Arc, Mutex, atomic::{AtomicUsize, Ordering}},
    time::{Duration, Instant},
};
use tokio::io::AsyncReadExt;
use tokio_util::io::ReaderStream;

pub const MAX_CONNECTIONS: usize = 32;
pub const STREAM_CHUNK_BYTES: usize = 64 * 1024;
const MAX_PENDING_OPENS: usize = 8;
const MAX_VIEWERS: usize = 1024;
pub const VIEWER_WINDOW: Duration = Duration::from_secs(90);
pub fn parse_range(value: &str, size: u64) -> Option<(u64, u64)> {
    let (unit, range) = value.trim().split_once('=')?;
    if !unit.eq_ignore_ascii_case("bytes") || size == 0 { return None; }
    let (a, b) = range.split_once('-')?;
    fn number(v: &str) -> Option<u64> {
        if v.is_empty() || !v.bytes().all(|b| b.is_ascii_digit()) { return None; }
        v.parse().ok()
    }
    if a.is_empty() {
        let suffix = number(b)?;
        return (suffix > 0).then(|| (size.saturating_sub(suffix), size - 1));
    }
    let start = number(a)?;
    let end = if b.is_empty() { size - 1 } else { number(b)?.min(size - 1) };
    (start < size && end >= start).then_some((start, end))
}

pub fn valid_id(id: &str) -> bool {
    (id.len() <= 19 && !id.starts_with('0') && !id.is_empty()
        && id.bytes().all(|b| b.is_ascii_digit()) && id.parse::<i64>().is_ok())
        || (id.len() == 36 && id.bytes().enumerate().all(|(i, b)| {
            if matches!(i, 8 | 13 | 18 | 23) { b == b'-' } else { b.is_ascii_digit() || (b'a'..=b'f').contains(&b) }
        }))
}

// Store a keyed, session-local fingerprint instead of duplicating IP/UA strings.
#[derive(Default)]
pub struct Viewers {
    seen: Mutex<HashMap<u64, Instant>>,
    hash: RandomState,
}
fn prefix_chars(s: &str, max: usize) -> &str {
    match s.char_indices().nth(max) { Some((i, _)) => &s[..i], None => s }
}
impl Viewers {
    pub fn key(&self, ip: &str, agent: &str) -> u64 {
        self.hash.hash_one((prefix_chars(ip, 64), prefix_chars(agent, 256)))
    }
    pub fn record(&self, key: u64, now: Instant) {
        let mut m = self.seen.lock().unwrap();
        if let Some(last) = m.get_mut(&key) { *last = now; return; }
        if m.len() >= MAX_VIEWERS {
            m.retain(|_, t| now.saturating_duration_since(*t) < VIEWER_WINDOW);
            if m.len() >= MAX_VIEWERS {
                if let Some(old) = m.iter().min_by_key(|(_, t)| **t).map(|(&k, _)| k) { m.remove(&old); }
            }
        }
        m.insert(key, now);
    }
    pub fn count_at(&self, now: Instant) -> usize {
        let mut m = self.seen.lock().unwrap();
        m.retain(|_, t| now.saturating_duration_since(*t) < VIEWER_WINDOW);
        m.len()
    }
    pub fn count(&self) -> usize { self.count_at(Instant::now()) }
}

pub struct Capacity {
    active: AtomicUsize,
    limit: Arc<AtomicUsize>,
    opens: Arc<tokio::sync::Semaphore>,
}
impl Capacity {
    pub fn new(limit: Arc<AtomicUsize>) -> Self { Self { active: AtomicUsize::new(0), limit, opens: Arc::new(tokio::sync::Semaphore::new(MAX_PENDING_OPENS)) } }
    pub fn active(&self) -> usize { self.active.load(Ordering::Acquire) }
    pub fn acquire(self: &Arc<Self>) -> Option<Permit> {
        let mut n = self.active();
        loop {
            if n >= self.limit.load(Ordering::Acquire).clamp(1, MAX_CONNECTIONS) { return None; }
            match self.active.compare_exchange_weak(n, n+1, Ordering::AcqRel, Ordering::Acquire) {
                Ok(_) => return Some(Permit(self.clone())),
                Err(v) => n = v,
            }
        }
    }
}
pub struct Permit(Arc<Capacity>);
impl Drop for Permit {
    fn drop(&mut self) { self.0.active.fetch_sub(1, Ordering::AcqRel); }
}
pub type Resolver = dyn Fn(&str) -> Option<File> + Send + Sync;
pub struct HttpState {
    pub probe: String,
    pub capacity: Arc<Capacity>,
    pub viewers: Arc<Viewers>,
    pub resolve: Arc<Resolver>,
}
pub fn router(state: Arc<HttpState>) -> Router {
    Router::new().fallback(serve).with_state(state)
}
fn response(code: StatusCode, body: Body) -> Response {
    Response::builder().status(code)
        .header("access-control-allow-origin", "*")
        .header("access-control-allow-methods", "GET, HEAD, OPTIONS")
        .header("access-control-allow-headers", "Range, Content-Type")
        .header("access-control-expose-headers", "Accept-Ranges, Content-Range, Content-Length")
        .header("cache-control", "private, no-store, no-transform")
        .header("x-content-type-options", "nosniff")
        .header("referrer-policy", "no-referrer")
        .header("connection", "close")
        .body(body).unwrap()
}
fn empty(code: StatusCode) -> Response { response(code, Body::empty()) }
fn put(r: &mut Response, name: header::HeaderName, value: impl ToString) {
    r.headers_mut().insert(name, value.to_string().parse().unwrap());
}
async fn serve(State(s): State<Arc<HttpState>>, method: Method, uri: Uri, mut headers: HeaderMap) -> Response {
    if method == Method::GET && uri.path().strip_prefix("/probe/") == Some(s.probe.as_str()) {
        return response(StatusCode::OK, Body::from(s.probe.clone()));
    }
    if !uri.path().strip_prefix("/stream/").and_then(|p| p.strip_suffix(".mp4")).is_some_and(valid_id) {
        return empty(StatusCode::NOT_FOUND);
    }
    if method == Method::OPTIONS { return empty(StatusCode::NO_CONTENT); }
    if method != Method::GET && method != Method::HEAD {
        let mut r = empty(StatusCode::METHOD_NOT_ALLOWED);
        put(&mut r, header::ALLOW, "GET, HEAD, OPTIONS");
        return r;
    }
    let permit = if method == Method::GET {
        match s.capacity.acquire() {
            Some(p) => Some(p),
            None => {
                let mut r = empty(StatusCode::SERVICE_UNAVAILABLE);
                put(&mut r, header::RETRY_AFTER, 2);
                return r;
            }
        }
    } else { None };
    // Reject excess metadata/file-open work instead of accumulating an unbounded
    // blocking-task queue (HEAD requests also use this gate).
    let Ok(open_guard) = s.capacity.opens.clone().try_acquire_owned() else {
        let mut r = empty(StatusCode::SERVICE_UNAVAILABLE);
        put(&mut r, header::RETRY_AFTER, 2);
        return r;
    };
    let range = headers.remove(header::RANGE);
    let resolver = s.resolve.clone();
    let opened = tokio::task::spawn_blocking(move || {
        let _open_guard = open_guard;
        let id = uri.path().strip_prefix("/stream/")?.strip_suffix(".mp4")?;
        let mut f = resolver(id)?;
        let size = f.seek(SeekFrom::End(0)).ok()?;
        if size == 0 { return None; }
        let window = range.as_ref().map(|v| parse_range(v.to_str().unwrap_or(""), size));
        let (start, end) = match window {
            Some(None) => return Some(Err(size)),
            Some(Some(pair)) => pair,
            None => (0, size - 1),
        };
        f.seek(SeekFrom::Start(start)).ok()?;
        Some(Ok((f, size, start, end, range.is_some())))
    }).await;
    let (file, size, start, end, partial) = match opened {
        Ok(Some(Ok(v))) => v,
        Ok(Some(Err(size))) => {
            let mut r = empty(StatusCode::RANGE_NOT_SATISFIABLE);
            put(&mut r, header::CONTENT_RANGE, format!("bytes */{size}"));
            put(&mut r, header::ACCEPT_RANGES, "bytes");
            return r;
        }
        _ => return empty(StatusCode::NOT_FOUND),
    };
    let length = end - start + 1;
    let body = if method == Method::HEAD { Body::empty() } else {
        let key = s.viewers.key(
            headers.get("cf-connecting-ip").and_then(|v| v.to_str().ok()).filter(|v| !v.is_empty()).unwrap_or("127.0.0.1"),
            headers.get(header::USER_AGENT).and_then(|v| v.to_str().ok()).unwrap_or(""),
        );
        let viewers = s.viewers.clone();
        // Bound both Tokio's file-read buffer and the response frame size.
        // Take limits total reads to the selected Range, ReaderStream yields owned Bytes
        // with backpressure and no whole-file/range buffering or payload clone.
        let mut file = tokio::fs::File::from_std(file);
        file.set_max_buf_size(STREAM_CHUNK_BYTES);
        let mut reader = ReaderStream::with_capacity(file.take(length), STREAM_CHUNK_BYTES);
        Body::from_stream(async_stream::stream! {
            let _permit = permit;
            let mut last: Option<Instant> = None;
            let mut left = length;
            while let Some(chunk) = reader.next().await {
                match chunk {
                    Ok(bytes) => {
                        left -= bytes.len() as u64;
                        let now = Instant::now();
                        if last.map(|t| now.duration_since(t) >= Duration::from_secs(1)).unwrap_or(true) {
                            viewers.record(key, now); last = Some(now);
                        }
                        yield Ok::<Bytes, std::io::Error>(bytes);
                    }
                    Err(e) => { yield Err(e); return; }
                }
            }
            if left != 0 { yield Err(std::io::Error::new(std::io::ErrorKind::UnexpectedEof, "MP4 truncated")); }
        })
    };
    let mut r = response(if partial { StatusCode::PARTIAL_CONTENT } else { StatusCode::OK }, body);
    put(&mut r, header::CONTENT_TYPE, "video/mp4");
    put(&mut r, header::CONTENT_LENGTH, length);
    put(&mut r, header::ACCEPT_RANGES, "bytes");
    if partial { put(&mut r, header::CONTENT_RANGE, format!("bytes {start}-{end}/{size}")); }
    r
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::{body::to_bytes, http::Request};
    use std::io::Write;
    use tower::ServiceExt;
    #[test]
    fn ranges_and_ids() {
        let n = 5_000_000_000;
        assert_eq!(parse_range("bytes=-2", n), Some((n-2,n-1)));
        assert_eq!(parse_range("bytes=4500000000-", n), Some((4_500_000_000,n-1)));
        assert_eq!(parse_range("bytes=-9000000000", n), Some((0,n-1)));
        for x in ["bytes=-0","bytes=3-2","bytes=5000000000-","bytes=0-1,3-4","bytes=-","bits=0-4","bytes=+1-2"] {
            assert_eq!(parse_range(x,n),None);
        }
        assert!(valid_id("2347aa4b-645f-4c6f-bfac-a06e27a020ff"));
        assert!(!valid_id("01"));
    }
    #[test]
    fn capacity_and_viewers() {
        let limit = Arc::new(AtomicUsize::new(1));
        let cap = Arc::new(Capacity::new(limit.clone()));
        let a = cap.acquire().unwrap();
        assert!(cap.acquire().is_none());
        limit.store(2, Ordering::Release);
        let b = cap.acquire().unwrap();
        drop(a); drop(b); assert_eq!(cap.active(),0);
        let v = Viewers::default(); let now = Instant::now();
        let key=v.key("ip","agent");
        v.record(key,now);
        v.record(key,now);
        assert_eq!(v.count_at(now),1);
        assert_eq!(v.count_at(now+VIEWER_WINDOW),0);
    }
    #[tokio::test]
    async fn http_protocol() {
        let mut temp = tempfile::NamedTempFile::new().unwrap();
        temp.write_all(b"0123456789").unwrap();
        let path = temp.path().to_owned();
        let cap = Arc::new(Capacity::new(Arc::new(AtomicUsize::new(1))));
        let r = router(Arc::new(HttpState {
            probe:"token".into(),capacity:cap.clone(),viewers:Arc::new(Viewers::default()),
            resolve:Arc::new(move |id| if id=="1" || id=="2347aa4b-645f-4c6f-bfac-a06e27a020ff" {File::open(&path).ok()} else {None}),
        }));
        for (method, url, range, code, expected) in [
            ("GET","/stream/1.mp4",None,200,"0123456789"),
            ("GET","/stream/1.mp4",Some("bytes=2-4"),206,"234"),
            ("HEAD","/stream/1.mp4",Some("bytes=-3"),206,""),
            ("OPTIONS","/stream/1.mp4",None,204,""),
            ("POST","/stream/1.mp4",None,405,""),
            ("GET","/stream/1.mp4",Some("bytes=10-"),416,""),
            ("GET","/stream/01.mp4",None,404,""),
            ("HEAD","/stream/2347aa4b-645f-4c6f-bfac-a06e27a020ff.mp4",None,200,""),
            ("GET","/probe/token",None,200,"token"),
        ] {
            let mut req = Request::builder().method(method).uri(url);
            if let Some(range) = range {req=req.header("range",range);}
            let res=r.clone().oneshot(req.body(Body::empty()).unwrap()).await.unwrap();
            assert_eq!(res.status().as_u16(),code);
            assert_eq!(res.headers()["access-control-allow-origin"],"*");
            assert_eq!(to_bytes(res.into_body(),1024).await.unwrap().as_ref(),expected.as_bytes());
            assert_eq!(cap.active(),0);
        }
        let held = r.clone().oneshot(Request::builder().uri("/stream/1.mp4").body(Body::empty()).unwrap()).await.unwrap();
        assert_eq!(cap.active(),1);
        let rejected = r.clone().oneshot(Request::builder().uri("/stream/1.mp4").body(Body::empty()).unwrap()).await.unwrap();
        assert_eq!(rejected.status(),503);
        drop(held); assert_eq!(cap.active(),0);
    }
    #[tokio::test]
    async fn bounded_frames_and_cancel_large_range() {
        let temp=tempfile::NamedTempFile::new().unwrap();
        temp.as_file().set_len(5_000_000_000).unwrap();
        let path=temp.path().to_owned();
        let cap=Arc::new(Capacity::new(Arc::new(AtomicUsize::new(2))));
        let viewers=Arc::new(Viewers::default());
        let r=router(Arc::new(HttpState{probe:"x".into(),capacity:cap.clone(),viewers:viewers.clone(),resolve:Arc::new(move |_|File::open(&path).ok())}));
        let req=|| Request::builder().uri("/stream/1.mp4").header("range","bytes=100-4999999999").header("cf-connecting-ip","192.0.2.1").header("user-agent","player").body(Body::empty()).unwrap();
        let res=r.clone().oneshot(req()).await.unwrap();
        assert_eq!(res.status(),206);
        assert_eq!(res.headers()["content-length"],"4999999900");
        let mut stream=res.into_body().into_data_stream();
        for _ in 0..8 {let b=stream.next().await.unwrap().unwrap();assert!(!b.is_empty()&&b.len()<=STREAM_CHUNK_BYTES);}
        assert_eq!(cap.active(),1);
        assert_eq!(viewers.count(),1);
        drop(stream);
        assert_eq!(cap.active(),0);
        let mut second=r.oneshot(req()).await.unwrap().into_body().into_data_stream();
        assert!(second.next().await.unwrap().unwrap().len()<=STREAM_CHUNK_BYTES);
        assert_eq!(viewers.count(),1);
        drop(second);assert_eq!(cap.active(),0);
    }
    #[tokio::test]
    async fn exact_range_across_multiple_chunks() {
        let mut temp=tempfile::NamedTempFile::new().unwrap();
        let expected:Vec<u8>=(0..(STREAM_CHUNK_BYTES*3+33)).map(|i|(i%251) as u8).collect();
        temp.write_all(&expected).unwrap();
        let path=temp.path().to_owned();
        let cap=Arc::new(Capacity::new(Arc::new(AtomicUsize::new(8))));
        let r=router(Arc::new(HttpState{probe:"x".into(),capacity:cap.clone(),viewers:Arc::new(Viewers::default()),resolve:Arc::new(move |_|File::open(&path).ok())}));
        let end=STREAM_CHUNK_BYTES*2+19;
        let res=r.oneshot(Request::builder().uri("/stream/1.mp4").header("range",format!("bytes=17-{end}")).body(Body::empty()).unwrap()).await.unwrap();
        assert_eq!(res.status(),206);
        let mut stream=res.into_body().into_data_stream();
        let mut pos=17;
        while let Some(chunk)=stream.next().await {let chunk=chunk.unwrap();assert!(chunk.len()<=STREAM_CHUNK_BYTES);assert_eq!(&chunk[..],&expected[pos..pos+chunk.len()]);pos+=chunk.len();}
        assert_eq!(pos,end+1);assert_eq!(cap.active(),0);
    }
    #[tokio::test]
    async fn metadata_open_gate_bounds_backlog() {
        let cap=Arc::new(Capacity::new(Arc::new(AtomicUsize::new(32))));
        let mut slots=Vec::new();
        for _ in 0..MAX_PENDING_OPENS {slots.push(cap.opens.clone().try_acquire_owned().unwrap());}
        let r=router(Arc::new(HttpState{probe:"x".into(),capacity:cap.clone(),viewers:Arc::new(Viewers::default()),resolve:Arc::new(|_|panic!("open should not run"))}));
        for method in ["HEAD","GET"] {
            let res=r.clone().oneshot(Request::builder().method(method).uri("/stream/1.mp4").body(Body::empty()).unwrap()).await.unwrap();
            assert_eq!(res.status(),503);assert_eq!(res.headers()["retry-after"],"2");assert_eq!(cap.active(),0);
        }
        drop(slots);assert_eq!(cap.opens.available_permits(),MAX_PENDING_OPENS);
    }
    #[test]
    fn viewer_map_bounded_and_unicode_safe() {
        let v=Viewers::default();let now=Instant::now();
        for i in 0..2000 {v.record(v.key(&i.to_string(),"player"),now);}
        assert_eq!(v.count_at(now),MAX_VIEWERS);
        let a="é".repeat(300);
        let b="é".repeat(256);
        assert_eq!(v.key("ip",&a),v.key("ip",&b));
        assert_eq!(v.count_at(now+VIEWER_WINDOW),0);
    }
    #[tokio::test]
    async fn sparse_large_file() {
        let mut temp=tempfile::NamedTempFile::new().unwrap();
        temp.as_file().set_len(5_000_000_000).unwrap();
        temp.seek(SeekFrom::End(-3)).unwrap();
        temp.write_all(b"end").unwrap();
        let path=temp.path().to_owned();
        let r=router(Arc::new(HttpState {probe:"x".into(),capacity:Arc::new(Capacity::new(Arc::new(AtomicUsize::new(8)))),viewers:Arc::new(Viewers::default()),resolve:Arc::new(move |_| File::open(&path).ok())}));
        let res=r.oneshot(Request::builder().uri("/stream/1.mp4").header("range","bytes=4999999997-").body(Body::empty()).unwrap()).await.unwrap();
        assert_eq!(res.headers()["content-range"],"bytes 4999999997-4999999999/5000000000");
        assert_eq!(to_bytes(res.into_body(),16).await.unwrap().as_ref(),b"end");
    }
}
