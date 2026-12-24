use jni::{
    objects::{JByteArray, JClass, JString},
    sys::{jbyteArray, jint, jlong, jstring},
    JNIEnv,
};
use reqwest::{header::{HeaderMap, HeaderName, HeaderValue}, Client, Method, Url};
use serde_json::json;
use std::{
    collections::HashMap,
    ptr,
    sync::{atomic::{AtomicI64, Ordering}, Arc, LazyLock, Mutex},
    time::Duration,
};
use tokio::{runtime::Runtime, sync::{mpsc, watch}};

const MAX_UPLOAD: usize = 32 * 1024 * 1024;
const MAX_CHUNK: usize = 16 * 1024;
static NEXT_ID: AtomicI64 = AtomicI64::new(1);
static SESSIONS: LazyLock<Mutex<HashMap<i64, Arc<Exchange>>>> = LazyLock::new(|| Mutex::new(HashMap::new()));
static RUNTIME: LazyLock<Result<Runtime, std::io::Error>> = LazyLock::new(|| {
    tokio::runtime::Builder::new_multi_thread().worker_threads(2).enable_all().thread_name("anychat-http").build()
});

struct Exchange {
    cancel: watch::Sender<bool>,
    headers: Mutex<mpsc::Receiver<String>>,
    chunks: Mutex<mpsc::Receiver<Result<Vec<u8>, ()>>>,
}

fn client(connect: u64, read: u64, total: u64) -> Result<Client, reqwest::Error> {
    let mut builder = Client::builder().connect_timeout(Duration::from_secs(connect))
        .redirect(reqwest::redirect::Policy::none()).retry(reqwest::retry::never())
        .pool_max_idle_per_host(6);
    if read != 0 { builder = builder.read_timeout(Duration::from_secs(read)); }
    if total != 0 { builder = builder.timeout(Duration::from_secs(total)); }
    builder.build()
}

static CHAT: LazyLock<Result<Client, reqwest::Error>> = LazyLock::new(|| client(20, 90, 0));
static CATALOG: LazyLock<Result<Client, reqwest::Error>> = LazyLock::new(|| client(20, 30, 35));
static IMAGE: LazyLock<Result<Client, reqwest::Error>> = LazyLock::new(|| client(20, 210, 240));
static AGENT: LazyLock<Result<Client, reqwest::Error>> = LazyLock::new(|| client(15, 20, 25));
static EVENTS: LazyLock<Result<Client, reqwest::Error>> = LazyLock::new(|| client(15, 0, 0));
static GALLERY: LazyLock<Result<Client, reqwest::Error>> = LazyLock::new(|| client(12, 20, 35));
static VIDEO: LazyLock<Result<Client, reqwest::Error>> = LazyLock::new(|| client(20, 60, 600));

fn client_for(profile: i32) -> Result<&'static Client, ()> {
    let selected = match profile {
        0 => &*CHAT, 1 => &*CATALOG, 2 => &*IMAGE, 3 => &*AGENT, 4 => &*EVENTS, 5 => &*GALLERY, 6 => &*VIDEO,
        _ => return Err(()),
    };
    selected.as_ref().map_err(|_| ())
}

fn headers(raw: &str) -> Result<HeaderMap, ()> {
    let pairs: Vec<(String, String)> = serde_json::from_str(raw).map_err(|_| ())?;
    let mut map = HeaderMap::new();
    for (name, value) in pairs {
        let name = HeaderName::from_bytes(name.as_bytes()).map_err(|_| ())?;
        let value = HeaderValue::from_str(&value).map_err(|_| ())?;
        map.append(name, value);
    }
    Ok(map)
}

fn start(url: &str, method: &str, raw_headers: &str, body: Option<Vec<u8>>, profile: i32) -> Result<i64, ()> {
    let url = Url::parse(url).map_err(|_| ())?;
    if !matches!(url.scheme(), "http" | "https") || !url.username().is_empty() || url.password().is_some() || url.fragment().is_some() {
        return Err(());
    }
    let method = Method::from_bytes(method.as_bytes()).map_err(|_| ())?;
    let client = client_for(profile)?;
    let mut request = client.request(method, url).headers(headers(raw_headers)?);
    if let Some(body) = body { request = request.body(body); }
    let runtime = RUNTIME.as_ref().map_err(|_| ())?;
    let (cancel, mut cancelled) = watch::channel(false);
    let (header_tx, header_rx) = mpsc::channel(1);
    let (chunk_tx, chunk_rx) = mpsc::channel(4);
    let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
    SESSIONS.lock().map_err(|_| ())?.insert(id, Arc::new(Exchange { cancel, headers: Mutex::new(header_rx), chunks: Mutex::new(chunk_rx) }));
    runtime.spawn(async move {
        let transfer = async {
            let mut response = match request.send().await {
                Ok(response) => response,
                Err(error) => {
                    // Report only a classification; the underlying URL can contain a Gemini key.
                    let _ = header_tx.send(json!({"error": if error.is_timeout() { "timeout" } else { "network" }}).to_string()).await;
                    return;
                },
            };
            let headers: Vec<_> = response.headers().iter().filter_map(|(name, value)| {
                value.to_str().ok().map(|value| (name.as_str(), value))
            }).collect();
            let metadata = json!({"code": response.status().as_u16(), "headers": headers,
                "http2": response.version() == reqwest::Version::HTTP_2}).to_string();
            if header_tx.send(metadata).await.is_err() { return; }
            loop {
                match response.chunk().await {
                    Ok(Some(chunk)) => for part in chunk.chunks(MAX_CHUNK) {
                        if chunk_tx.send(Ok(part.to_vec())).await.is_err() { return; }
                    },
                    Ok(None) => return,
                    Err(_) => { let _ = chunk_tx.send(Err(())).await; return; }
                }
            }
        };
        tokio::select! { biased; _ = cancelled.changed() => {}, _ = transfer => {} }
    });
    Ok(id)
}

fn exchange(id: i64) -> Option<Arc<Exchange>> { SESSIONS.lock().ok()?.get(&id).cloned() }

fn cancel(id: i64) {
    if let Some(exchange) = SESSIONS.lock().ok().and_then(|mut items| items.remove(&id)) {
        let _ = exchange.cancel.send(true);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_anychat_app_nativeui_network_RustHttpBridge_nativeStart(
    mut env: JNIEnv, _: JClass, url: JString, method: JString, headers: JString, body: JByteArray, profile: jint,
) -> jlong {
    let result = (|| {
        let url: String = env.get_string(&url).map_err(|_| ())?.into();
        let method: String = env.get_string(&method).map_err(|_| ())?.into();
        let headers: String = env.get_string(&headers).map_err(|_| ())?.into();
        let body = if body.is_null() { None } else {
            if env.get_array_length(&body).map_err(|_| ())? as usize > MAX_UPLOAD { return Err(()); }
            Some(env.convert_byte_array(&body).map_err(|_| ())?)
        };
        start(&url, &method, &headers, body, profile)
    })();
    result.unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_anychat_app_nativeui_network_RustHttpBridge_nativeHeaders(
    env: JNIEnv, _: JClass, id: jlong,
) -> jstring {
    let result = exchange(id).and_then(|exchange| exchange.headers.lock().ok()?.blocking_recv());
    result.and_then(|value| env.new_string(value).ok()).map_or(ptr::null_mut(), JString::into_raw)
}

#[no_mangle]
pub extern "system" fn Java_com_anychat_app_nativeui_network_RustHttpBridge_nativeRead(
    mut env: JNIEnv, _: JClass, id: jlong,
) -> jbyteArray {
    let Some(exchange) = exchange(id) else { let _ = env.throw_new("java/io/IOException", "HTTP canceled"); return ptr::null_mut(); };
    let next = match exchange.chunks.lock() { Ok(mut reader) => reader.blocking_recv(), Err(_) => Some(Err(())) };
    match next {
        Some(Ok(bytes)) => env.byte_array_from_slice(&bytes).map_or(ptr::null_mut(), JByteArray::into_raw),
        Some(Err(())) => { let _ = env.throw_new("java/io/IOException", "HTTP stream interrupted"); ptr::null_mut() },
        None => ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_anychat_app_nativeui_network_RustHttpBridge_nativeCancel(_: JNIEnv, _: JClass, id: jlong) {
    cancel(id);
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::{io::{Read, Write}, net::TcpListener, thread};

    #[test]
    fn response_arrives_in_order_and_redirects_are_not_followed() {
        let server = TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}/", server.local_addr().unwrap());
        let worker = thread::spawn(move || {
            let (mut client, _) = server.accept().unwrap();
            client.set_read_timeout(Some(Duration::from_secs(3))).unwrap();
            let mut request = Vec::new();
            while !request.ends_with(b"\r\n\r\n") { let mut byte = [0]; client.read_exact(&mut byte).unwrap(); request.push(byte[0]); }
            assert!(String::from_utf8_lossy(&request).contains("x-fixture: native"));
            client.write_all(b"HTTP/1.1 302 Found\r\nLocation: /never\r\nContent-Length: 6\r\n\r\n").unwrap();
            client.write_all(b"abc").unwrap();
            client.write_all(b"def").unwrap();
        });
        let id = start(&url, "GET", r#"[["x-fixture","native"]]"#, None, 1).unwrap();
        let exchange = exchange(id).unwrap();
        assert!(exchange.headers.lock().unwrap().blocking_recv().unwrap().contains("302"));
        let mut reader = exchange.chunks.lock().unwrap();
        let mut bytes = Vec::new();
        while let Some(part) = reader.blocking_recv() { bytes.extend(part.unwrap()); }
        assert_eq!(bytes, b"abcdef");
        cancel(id);
        worker.join().unwrap();
    }
}
