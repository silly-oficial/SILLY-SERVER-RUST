use axum::{
    body::{Body, Bytes}, extract::State,
    http::{header, HeaderMap, Method, StatusCode, Uri},
    response::Response, Router,
};
use futures_util::StreamExt;
use std::{
    collections::HashMap, fs::File, io::{Seek, SeekFrom},
    sync::{Arc, Mutex, atomic::{AtomicUsize, Ordering}},
    time::{Duration, Instant},
};
use tokio::io::AsyncReadExt;
use tokio_util::io::ReaderStream;

pub const MAX_CONNECTIONS: usize = 32;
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
        || (id.len() == 36 && uuid::Uuid::parse_str(id).map(|v| v.to_string() == id).unwrap_or(false))
}

#[derive(Default)]
pub struct Viewers(Mutex<HashMap<(String, String), Instant>>);
impl Viewers {
    pub fn record(&self, key: (String, String), now: Instant) {
        let mut m = self.0.lock().unwrap();
        m.insert(key, now);
        if m.len() > 1024 {
            if let Some(old) = m.iter().min_by_key(|(_, t)| **t).map(|(k, _)| k.clone()) { m.remove(&old); }
        }
    }
    pub fn count_at(&self, now: Instant) -> usize {
        let mut m = self.0.lock().unwrap();
        m.retain(|_, t| now.saturating_duration_since(*t) < VIEWER_WINDOW);
        m.len()
    }
    pub fn count(&self) -> usize { self.count_at(Instant::now()) }
}

pub struct Capacity {
    active: AtomicUsize,
    limit: Arc<AtomicUsize>,
}
impl Capacity {
    pub fn new(limit: Arc<AtomicUsize>) -> Self { Self { active: AtomicUsize::new(0), limit } }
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
async fn serve(State(s): State<Arc<HttpState>>, method: Method, uri: Uri, headers: HeaderMap) -> Response {
    if method == Method::GET && uri.path() == format!("/probe/{}", s.probe) {
        return response(StatusCode::OK, Body::from(s.probe.clone()));
    }
    let Some(id) = uri.path().strip_prefix("/stream/").and_then(|p| p.strip_suffix(".mp4")).filter(|p| valid_id(p)) else {
        return empty(StatusCode::NOT_FOUND);
    };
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
    let range = headers.get(header::RANGE).map(|v| v.to_str().unwrap_or("").to_owned());
    let id = id.to_owned();
    let resolver = s.resolve.clone();
    let opened = tokio::task::spawn_blocking(move || {
        let mut f = resolver(&id)?;
        let size = f.seek(SeekFrom::End(0)).ok()?;
        if size == 0 { return None; }
        let window = range.as_ref().map(|v| parse_range(v, size));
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
        let key = (
            headers.get("cf-connecting-ip").and_then(|v| v.to_str().ok()).unwrap_or("127.0.0.1").chars().take(64).collect::<String>(),
            headers.get(header::USER_AGENT).and_then(|v| v.to_str().ok()).unwrap_or("").chars().take(256).collect::<String>(),
        );
        let viewers = s.viewers.clone();
        let mut reader = ReaderStream::with_capacity(tokio::fs::File::from_std(file).take(length), 64 * 1024);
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
                            viewers.record(key.clone(), now); last = Some(now);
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
        v.record(("ip".into(),"agent".into()),now);
        v.record(("ip".into(),"agent".into()),now);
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
