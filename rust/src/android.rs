use crate::http::{self, Capacity, HttpState, Viewers};
use jni::{JNIEnv, JavaVM, objects::{GlobalRef,JClass,JObject,JString,JValue}, sys::{jboolean,jint,jlong,jstring}};
use serde::{Deserialize,Serialize};
use serde_json::{json,Value};
use std::{
    fs::{self,File}, io::{BufRead,BufReader,Seek,SeekFrom,Write}, os::fd::FromRawFd,
    path::PathBuf, process::{Child,Command,Stdio},
    sync::{Arc,Mutex,OnceLock,atomic::{AtomicBool,AtomicUsize,Ordering}},
    thread, time::{Duration,Instant},
};

struct Platform { vm: JavaVM, class: GlobalRef }
impl Platform {
    fn call_string(&self, method: &str, arg: &str) -> Result<String,String> {
        let mut env = self.vm.attach_current_thread().map_err(|e|e.to_string())?;
        let cls: &JClass = self.class.as_obj().into();
        let arg = JObject::from(env.new_string(arg).map_err(|e|e.to_string())?);
        let result = env.call_static_method(cls,method,"(Ljava/lang/String;)Ljava/lang/String;",&[JValue::Object(&arg)]);
        if env.exception_check().unwrap_or(false) { let _=env.exception_clear(); return Err("Não foi possível acessar o documento.".into()); }
        let object = result.map_err(|e|e.to_string())?.l().map_err(|e|e.to_string())?;
        if object.is_null() { return Err("Documento indisponível.".into()); }
        let value: String = env.get_string(&JString::from(object)).map_err(|e|e.to_string())?.into();
        Ok(value)
    }
    fn open(&self, uri: &str) -> Option<File> {
        let mut env=self.vm.attach_current_thread().ok()?;
        let cls: &JClass = self.class.as_obj().into();
        let arg=JObject::from(env.new_string(uri).ok()?);
        let result=env.call_static_method(cls,"openFd","(Ljava/lang/String;)I",&[JValue::Object(&arg)]);
        if env.exception_check().unwrap_or(false) { let _=env.exception_clear(); return None; }
        let fd=result.ok()?.i().ok()?;
        if fd < 0 {None} else {
            // Java transfers ownership with ParcelFileDescriptor.detachFd().
            Some(unsafe { File::from_raw_fd(fd) })
        }
    }
    fn release(&self, uri: &str) { let _=self.call_string("releaseDocument",uri); }
    fn probe(&self, address:&str, token:&str)->bool {
        let Ok(mut env)=self.vm.attach_current_thread() else {return false};
        let cls: &JClass = self.class.as_obj().into();
        let Ok(a)=env.new_string(address) else {return false};
        let Ok(t)=env.new_string(token) else {return false};
        let a=JObject::from(a); let t=JObject::from(t);
        let result=env.call_static_method(cls,"checkProbe","(Ljava/lang/String;Ljava/lang/String;)Z",&[JValue::Object(&a),JValue::Object(&t)]);
        if env.exception_check().unwrap_or(false) {let _=env.exception_clear();return false;}
        result.ok().and_then(|v|v.z().ok()).unwrap_or(false)
    }
}
#[derive(Clone,Serialize,Deserialize)]
struct Document { id:i64, uri:String, name:String, #[serde(default)] legacy:Option<String>, #[serde(skip)] missing:bool }
#[derive(Clone,Serialize,Deserialize)]
struct Catalog { last_id:i64, limit:usize, documents:Vec<Document> }
impl Catalog {
    fn migrate(legacy:&str, limit:usize)->Self {
        let mut c=Self{last_id:0,limit:limit.clamp(1,32),documents:vec![]};
        if let Ok(Value::Object(entries))=serde_json::from_str::<Value>(legacy) {
            c.last_id=entries.get("last_video_id").and_then(Value::as_i64).unwrap_or(0).max(0);
            for key in entries.keys() { if let Ok(n)=key.parse::<i64>() { c.last_id=c.last_id.max(n); } }
            for (key,val) in entries {
                let Some(raw)=val.as_str() else {continue};
                let Ok(record)=serde_json::from_str::<Value>(raw) else {continue};
                let Some(uri)=record.get("uri").and_then(Value::as_str).filter(|v|v.starts_with("content:")) else {continue};
                let name=record.get("name").and_then(Value::as_str).unwrap_or("Vídeo MP4").to_owned();
                let (id,legacy)=if let Ok(id)=key.parse::<i64>() {
                    if id<=0 {continue}
                    (id,record.get("legacyId").and_then(Value::as_str).filter(|v|v.len()==36&&http::valid_id(v)).map(str::to_owned))
                } else if key.len()==36&&http::valid_id(&key) {
                    let Some(id)=c.last_id.checked_add(1) else {continue};
                    c.last_id=id;(id,Some(key))
                } else {continue};
                c.documents.push(Document{id,uri:uri.into(),name,legacy,missing:false});
            }
        }
        c.sort();c
    }
    fn sort(&mut self){self.documents.sort_by_key(|d|d.name.to_lowercase());}
}
struct App {
    platform:Platform, dir:PathBuf, binary:PathBuf, catalog:Mutex<Catalog>,
    limit:Arc<AtomicUsize>, session:Mutex<Option<Arc<Session>>>,
}
struct Session {
    stop:AtomicBool, status:Mutex<(String,String)>, child:Mutex<Option<Child>>,
    capacity:Arc<Capacity>, viewers:Arc<Viewers>, shutdown:tokio::sync::Notify,
}
impl Session {
    fn set(&self,status:&str, detail:&str){if !self.stop.load(Ordering::Acquire){*self.status.lock().unwrap()=(status.into(),detail.into());}}
    fn stopped(&self)->bool{self.stop.load(Ordering::Acquire)}
    fn cancel(&self){
        self.stop.store(true,Ordering::Release);self.shutdown.notify_one();
        if let Some(child)=self.child.lock().unwrap().as_mut(){let _=child.kill();}
    }
    fn sleep(&self,d:Duration){
        let end=Instant::now()+d;
        while !self.stopped()&&Instant::now()<end{thread::sleep(Duration::from_millis(100));}
    }
    fn alive(&self)->bool {
        self.child.lock().unwrap().as_mut().map(|c|matches!(c.try_wait(),Ok(None))).unwrap_or(false)
    }
    fn reap(&self){if let Some(mut child)=self.child.lock().unwrap().take(){let _=child.kill();let _=child.wait();}}
}
static APP:OnceLock<Arc<App>>=OnceLock::new();
impl App {
    fn save(&self,c:&Catalog)->Result<(),String>{
        let tmp=self.dir.join("catalog.json.tmp");
        let bytes=serde_json::to_vec(c).map_err(|e|e.to_string())?;
        let mut f=File::create(&tmp).map_err(|e|e.to_string())?;
        f.write_all(&bytes).and_then(|_|f.sync_all()).map_err(|e|e.to_string())?;
        fs::rename(tmp,self.dir.join("catalog.json")).map_err(|e|e.to_string())?;
        Ok(())
    }
    fn add(&self,uri:String)->Result<String,String>{
        if !uri.starts_with("content:"){return Err("Selecione um arquivo pelo seletor Android.".into());}
        if self.catalog.lock().unwrap().documents.iter().any(|d|d.uri==uri){return Ok("Arquivo já está na lista.".into());}
        let name=self.platform.call_string("takeDocument",&uri)?;
        let result=(||{
            let mut f=self.platform.open(&uri).ok_or("Arquivo indisponível.")?;
            let n=f.seek(SeekFrom::End(0)).map_err(|_|"Esse provedor não permite avanço no vídeo. Selecione um MP4 salvo no aparelho.")?;
            if n==0{return Err("O arquivo está vazio.".into());}
            let mut c=self.catalog.lock().unwrap();
            let mut next=c.clone();
            next.last_id=next.last_id.checked_add(1).ok_or("Limite de identificadores atingido.")?;
            next.documents.push(Document{id:next.last_id,uri:uri.clone(),name,legacy:None,missing:false});
            next.sort();self.save(&next)?;*c=next;Ok("MP4 adicionado.".into())
        })();
        if result.is_err(){self.platform.release(&uri);}
        result
    }
    fn remove(&self,id:i64)->Result<String,String>{
        let mut c=self.catalog.lock().unwrap();
        let Some(doc)=c.documents.iter().find(|d|d.id==id).cloned() else {return Ok("Arquivo já removido.".into())};
        let mut next=c.clone();next.documents.retain(|d|d.id!=id);
        self.save(&next)?;*c=next;drop(c);self.platform.release(&doc.uri);Ok("Removido da lista.".into())
    }
    fn set_limit(&self,n:usize)->Result<String,String>{
        if !(1..=32).contains(&n){return Err("Informe um limite de 1 a 32.".into());}
        let mut c=self.catalog.lock().unwrap();let mut next=c.clone();next.limit=n;
        self.save(&next)?;*c=next;self.limit.store(n,Ordering::Release);Ok("Limite salvo.".into())
    }
    fn validate(&self){
        let docs=self.catalog.lock().unwrap().documents.clone();
        for doc in docs {
            let missing=self.platform.open(&doc.uri).and_then(|mut f|f.seek(SeekFrom::End(0)).ok()).map(|n|n==0).unwrap_or(true);
            if let Some(current)=self.catalog.lock().unwrap().documents.iter_mut().find(|d|d.id==doc.id&&d.uri==doc.uri){current.missing=missing;}
        }
    }
    fn resolve(&self,id:&str)->Option<File>{
        let numeric=id.parse::<i64>().ok();
        let uri=self.catalog.lock().unwrap().documents.iter().find(|d|numeric==Some(d.id)||d.legacy.as_deref()==Some(id))?.uri.clone();
        self.platform.open(&uri)
    }
    fn snapshot(&self, include_videos:bool)->String{
        let session=self.session.lock().unwrap().clone();
        let (state,detail,active,viewers)=if let Some(s)=session{
            let (state,detail)=s.status.lock().unwrap().clone();
            (state,detail,s.capacity.active(),s.viewers.count())
        }else{("offline".into(),String::new(),0,0)};
        let c=self.catalog.lock().unwrap();
        let videos:Vec<_>=c.documents.iter().filter(|_|include_videos).map(|d|json!({"id":d.id,"name":d.name,"missing":d.missing,"link":if state=="online"&&!d.missing {format!("{detail}/stream/{}.mp4",d.id)}else{String::new()}})).collect();
        json!({"state":state,"detail":detail,"active":active,"viewers":viewers,"limit":c.limit,"videos":videos}).to_string()
    }
    fn start(self:&Arc<Self>)->bool{
        let mut slot=self.session.lock().unwrap();
        if let Some(s)=slot.as_ref(){
            if !s.stopped()&&s.status.lock().unwrap().0!="error"{return true;}
            s.cancel();
        }
        let session=Arc::new(Session{stop:AtomicBool::new(false),status:Mutex::new(("connecting".into(),String::new())),child:Mutex::new(None),capacity:Arc::new(Capacity::new(self.limit.clone())),viewers:Arc::new(Viewers::default()),shutdown:tokio::sync::Notify::new()});
        *slot=Some(session.clone());
        let app=self.clone();let s=session.clone();
        if thread::Builder::new().name("silly-server".into()).spawn(move||{
            if let Err(e)=run(app,&s){s.set("error",&e);}
            s.reap();
        }).is_err(){session.set("error","Não foi possível iniciar o servidor.");return false;}
        true
    }
    fn stop(&self){
        let mut slot=self.session.lock().unwrap();
        if let Some(s)=slot.as_ref(){s.cancel();if s.status.lock().unwrap().0=="error"{return;}}
        *slot=None;
    }
}
fn run(app:Arc<App>,s:&Arc<Session>)->Result<(),String>{
    let rt=tokio::runtime::Builder::new_multi_thread().worker_threads(2).max_blocking_threads(6).thread_keep_alive(Duration::from_secs(10)).enable_all().build().map_err(|e|e.to_string())?;
    let listener=rt.block_on(async{tokio::net::TcpListener::bind(("127.0.0.1",0)).await}).map_err(|e|e.to_string())?;
    let port=listener.local_addr().map_err(|e|e.to_string())?.port();
    let token=uuid::Uuid::new_v4().to_string();
    let app2=app.clone();
    let state=Arc::new(HttpState{probe:token.clone(),capacity:s.capacity.clone(),viewers:s.viewers.clone(),resolve:Arc::new(move |id|app2.resolve(id))});
    let shutdown=s.clone();
    let server=rt.spawn(async move{
        tokio::select!{_ = axum::serve(listener,http::router(state)).into_future()=>{},_ = shutdown.shutdown.notified()=>{}}
    });
    let result=tunnel(&app,s,port,&token);
    server.abort();rt.shutdown_timeout(Duration::from_secs(2));result
}
use std::future::IntoFuture;
fn tunnel(app:&App,s:&Arc<Session>,port:u16,token:&str)->Result<(),String>{
    let hosts=regex::Regex::new(r"https://[A-Za-z0-9.-]+").unwrap();
    let valid=regex::Regex::new(r"^https://[a-z0-9]+(?:-[a-z0-9]+)*[.]trycloudflare[.]com$").unwrap();
    while !s.stopped(){
        s.set("connecting","");
        let mut cmd=Command::new(&app.binary);
        cmd.args(["tunnel","--no-autoupdate","--protocol","http2","--url",&format!("http://127.0.0.1:{port}")])
            .current_dir(&app.dir).env("SSL_CERT_DIR","/apex/com.android.conscrypt/cacerts:/system/etc/security/cacerts")
            .stdin(Stdio::null()).stdout(Stdio::piped()).stderr(Stdio::piped());
        let mut child=cmd.spawn().map_err(|_|"Executável do túnel indisponível.".to_owned())?;
        let stdout=child.stdout.take();let stderr=child.stderr.take();
        {let mut slot=s.child.lock().unwrap();if s.stopped(){let _=child.kill();let _=child.wait();return Ok(());}*slot=Some(child);}
        let candidate=Arc::new(Mutex::new(String::new()));
        let mut readers=vec![];
        for reader in [stdout.map(|r|Box::new(r) as Box<dyn std::io::Read+Send>),stderr.map(|r|Box::new(r) as Box<dyn std::io::Read+Send>)].into_iter().flatten(){
            let candidate=candidate.clone();let hosts=hosts.clone();let valid=valid.clone();
            readers.push(thread::spawn(move||{
                for line in BufReader::new(reader).lines().map_while(Result::ok){
                    for m in hosts.find_iter(&line){let url=m.as_str();if url!="https://api.trycloudflare.com"&&valid.is_match(url){*candidate.lock().unwrap()=url.to_owned();}}
                }
            }));
        }
        let mut online=String::new();let mut deadline=Instant::now()+Duration::from_secs(90);
        let mut timed_out=false;
        while !s.stopped()&&s.alive(){
            let url=candidate.lock().unwrap().clone();
            if !url.is_empty()&&app.platform.probe(&url,token){
                if s.stopped(){break;}
                if online!=url{s.set("online",&url);online=url;}
                s.sleep(Duration::from_secs(5));
            }else{
                if !online.is_empty(){online.clear();s.set("connecting","");deadline=Instant::now()+Duration::from_secs(45);}
                if Instant::now()>=deadline{timed_out=true;break;}
                s.sleep(Duration::from_millis(1500));
            }
        }
        s.reap();for reader in readers{let _=reader.join();}
        if s.stopped(){return Ok(());}
        if timed_out{return Err("O túnel não respondeu por HTTPS. Confira a internet e a conexão TCP 7844.".into());}
        s.set("connecting","");s.sleep(Duration::from_secs(3));
    }
    Ok(())
}
fn string(env:&mut JNIEnv,s:JString)->String{env.get_string(&s).map(|s|s.into()).unwrap_or_default()}
fn out(env:&mut JNIEnv,s:impl AsRef<str>)->jstring{env.new_string(s.as_ref()).map(|s|s.into_raw()).unwrap_or(std::ptr::null_mut())}
fn message(result:Result<String,String>)->String{result.unwrap_or_else(|e|format!("Erro: {e}"))}

#[no_mangle]
pub extern "system" fn Java_baby_silly_server_NativeBridge_init(mut env:JNIEnv, cls:JClass, dir:JString, binary:JString, legacy:JString, limit:jint)->jstring{
    if APP.get().is_some(){return out(&mut env,"");}
    let dir=PathBuf::from(string(&mut env,dir));let binary=PathBuf::from(string(&mut env,binary));let legacy=string(&mut env,legacy);
    let result=(||->Result<(),String>{
        fs::create_dir_all(&dir).map_err(|e|e.to_string())?;
        let path=dir.join("catalog.json");
        let existed=path.exists();
        let catalog=if existed{
            // Do not overwrite a malformed catalogue; keep it intact for recovery.
            serde_json::from_reader::<_,Catalog>(File::open(&path).map_err(|e|e.to_string())?).map_err(|e|e.to_string())?
        }else{
            let pending=dir.join("catalog.json.tmp");
            if pending.exists() {
                match File::open(&pending).ok().and_then(|f|serde_json::from_reader::<_,Catalog>(f).ok()) {
                    Some(c)=>c,
                    None=>Catalog::migrate(&legacy,limit.max(1) as usize),
                }
            } else {Catalog::migrate(&legacy,limit.max(1) as usize)}
        };
        let platform=Platform{vm:env.get_java_vm().map_err(|e|e.to_string())?,class:env.new_global_ref(cls).map_err(|e|e.to_string())?};
        let app=Arc::new(App{platform,dir,binary,limit:Arc::new(AtomicUsize::new(catalog.limit.clamp(1,32))),catalog:Mutex::new(catalog),session:Mutex::new(None)});
        if !existed { app.save(&app.catalog.lock().unwrap())?; }
        APP.set(app).map_err(|_|"Já inicializado.".to_owned())?;Ok(())
    })();
    out(&mut env,result.err().unwrap_or_default())
}
#[no_mangle]
pub extern "system" fn Java_baby_silly_server_NativeBridge_snapshot(mut env:JNIEnv,_:JClass)->jstring{out(&mut env,APP.get().map(|a|a.snapshot(true)).unwrap_or_else(||"{}".into()))}
#[no_mangle]
pub extern "system" fn Java_baby_silly_server_NativeBridge_serviceSnapshot(mut env:JNIEnv,_:JClass)->jstring{out(&mut env,APP.get().map(|a|a.snapshot(false)).unwrap_or_else(||"{}".into()))}
#[no_mangle]
pub extern "system" fn Java_baby_silly_server_NativeBridge_add(mut env:JNIEnv,_:JClass,uri:JString)->jstring{let uri=string(&mut env,uri);out(&mut env,message(APP.get().ok_or_else(||"Servidor não inicializado.".to_owned()).and_then(|app|app.add(uri))))}
#[no_mangle]
pub extern "system" fn Java_baby_silly_server_NativeBridge_remove(mut env:JNIEnv,_:JClass,id:jlong)->jstring{out(&mut env,message(APP.get().ok_or_else(||"Servidor não inicializado.".to_owned()).and_then(|app|app.remove(id))))}
#[no_mangle]
pub extern "system" fn Java_baby_silly_server_NativeBridge_setLimit(mut env:JNIEnv,_:JClass,n:jint)->jstring{out(&mut env,message(APP.get().ok_or_else(||"Servidor não inicializado.".to_owned()).and_then(|app|app.set_limit(n as usize))))}
#[no_mangle]
pub extern "system" fn Java_baby_silly_server_NativeBridge_validate(_:JNIEnv,_:JClass){if let Some(a)=APP.get(){a.validate();}}
#[no_mangle]
pub extern "system" fn Java_baby_silly_server_NativeBridge_start(_:JNIEnv,_:JClass)->jboolean{APP.get().map(|a|a.start()).unwrap_or(false) as jboolean}
#[no_mangle]
pub extern "system" fn Java_baby_silly_server_NativeBridge_stop(_:JNIEnv,_:JClass){if let Some(a)=APP.get(){a.stop();}}
