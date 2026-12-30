//! Generic localhost reverse proxy (HTTP + WebSocket) backed by `services.json`.

use std::collections::BTreeMap;
use std::io::Write;
use std::path::Path;
use std::sync::Arc;

use axum::body::{Body, to_bytes};
use axum::extract::ws::rejection::WebSocketUpgradeRejection;
use axum::extract::ws::{Message as AxumMsg, WebSocket, WebSocketUpgrade};
use axum::extract::{Path as AxumPath, Request, State};
use axum::http::{HeaderName, HeaderValue, StatusCode, header};
use axum::response::{IntoResponse, Response};
use flate2::Compression;
use flate2::write::GzEncoder;
use futures_util::{SinkExt, StreamExt};
use tokio_tungstenite::tungstenite::Message as TungMsg;

use crate::AppState;

const MAX_BODY: usize = 32 * 1024 * 1024;

pub type ProxyMap = BTreeMap<String, String>;

/// Loads `service -> upstream URL` mappings from JSON. Missing file yields an empty map.
pub fn load_map(path: &Path) -> Result<ProxyMap, String> {
    match std::fs::read_to_string(path) {
        Ok(text) => serde_json::from_str(&text)
            .map_err(|e| format!("invalid services file {}: {e}", path.display())),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(BTreeMap::new()),
        Err(e) => Err(format!("can't read {}: {e}", path.display())),
    }
}

pub async fn forward_root(
    State(state): State<Arc<AppState>>,
    AxumPath(service): AxumPath<String>,
    ws: Result<WebSocketUpgrade, WebSocketUpgradeRejection>,
    req: Request,
) -> Response {
    forward_service(&state, &service, "", ws.ok(), req).await
}

pub async fn forward_path(
    State(state): State<Arc<AppState>>,
    AxumPath((service, path)): AxumPath<(String, String)>,
    ws: Result<WebSocketUpgrade, WebSocketUpgradeRejection>,
    req: Request,
) -> Response {
    forward_service(&state, &service, &path, ws.ok(), req).await
}

fn upstream_url(base: &str, path: &str, query: Option<&str>) -> String {
    let q = query.map(|q| format!("?{q}")).unwrap_or_default();
    let suffix = path.trim_start_matches('/');
    if suffix.is_empty() {
        format!("{}{}", base.trim_end_matches('/'), q)
    } else {
        format!("{}/{}{}", base.trim_end_matches('/'), suffix, q)
    }
}

fn to_ws_url(http_url: &str) -> String {
    if let Some(rest) = http_url.strip_prefix("https://") {
        format!("wss://{rest}")
    } else if let Some(rest) = http_url.strip_prefix("http://") {
        format!("ws://{rest}")
    } else {
        http_url.to_string()
    }
}

async fn forward_service(
    state: &AppState,
    service: &str,
    path: &str,
    ws: Option<WebSocketUpgrade>,
    req: Request,
) -> Response {
    let Some(base) = state.proxies.get(service) else {
        return (StatusCode::NOT_FOUND, format!("unknown service: {service}")).into_response();
    };
    // Local WebSocket services need not open a TCP port. The socket comes
    // exclusively from desktop configuration, never from the request path.
    if let Some(socket) = base.strip_prefix("unix-ws:") {
        let Some(upgrade) = ws else {
            return StatusCode::UPGRADE_REQUIRED.into_response();
        };
        let Some(dir) = std::env::var_os("XDG_RUNTIME_DIR") else {
            return StatusCode::SERVICE_UNAVAILABLE.into_response();
        };
        let url = upstream_url("ws://localhost", path, req.uri().query());
        let path = std::path::PathBuf::from(dir).join(socket);
        return unix_ws(upgrade, path, url).await;
    }
    let url = upstream_url(base, path, req.uri().query());
    if let Some(upgrade) = ws {
        let ws_url = to_ws_url(&url);
        return upgrade.on_upgrade(move |client| bridge_ws(client, ws_url));
    }
    forward_http(&state.client, &url, req).await
}

async fn unix_ws(upgrade: WebSocketUpgrade, path: std::path::PathBuf, url: String) -> Response {
    let Ok(stream) = tokio::net::UnixStream::connect(path).await else {
        return StatusCode::BAD_GATEWAY.into_response();
    };
    let Ok((upstream, _)) = tokio_tungstenite::client_async(url, stream).await else {
        return StatusCode::BAD_GATEWAY.into_response();
    };
    upgrade.on_upgrade(move |client| relay(client, upstream))
}

async fn bridge_ws(client: WebSocket, ws_url: String) {
    let Ok((upstream, _)) = tokio_tungstenite::connect_async(&ws_url).await else {
        log::warn!("PROXY WS: failed to connect to {ws_url}");
        return;
    };
    relay(client, upstream).await;
}

async fn relay<S>(client: WebSocket, upstream: tokio_tungstenite::WebSocketStream<S>)
where
    S: tokio::io::AsyncRead + tokio::io::AsyncWrite + Send + Unpin,
{
    let (mut c_tx, mut c_rx) = client.split();
    let (mut u_tx, mut u_rx) = upstream.split();

    let c_to_u = async {
        while let Some(Ok(msg)) = c_rx.next().await {
            let mapped = match msg {
                AxumMsg::Text(t) => TungMsg::Text(t.to_string().into()),
                AxumMsg::Binary(b) => TungMsg::Binary(b),
                AxumMsg::Ping(p) => TungMsg::Ping(p),
                AxumMsg::Pong(p) => TungMsg::Pong(p),
                AxumMsg::Close(_) => break,
            };
            if u_tx.send(mapped).await.is_err() {
                break;
            }
        }
    };
    let u_to_c = async {
        while let Some(Ok(msg)) = u_rx.next().await {
            let mapped = match msg {
                TungMsg::Text(t) => AxumMsg::Text(t.to_string().into()),
                TungMsg::Binary(b) => AxumMsg::Binary(b),
                TungMsg::Ping(p) => AxumMsg::Ping(p),
                TungMsg::Pong(p) => AxumMsg::Pong(p),
                TungMsg::Close(frame) => {
                    AxumMsg::Close(frame.map(|f| axum::extract::ws::CloseFrame {
                        code: f.code.into(),
                        reason: f.reason.to_string().into(),
                    }))
                }
                TungMsg::Frame(_) => continue,
            };
            if c_tx.send(mapped).await.is_err() {
                break;
            }
        }
    };
    tokio::select! {
        _ = c_to_u => {}
        _ = u_to_c => {}
    }
}

async fn forward_http(client: &reqwest::Client, url: &str, req: Request) -> Response {
    let method = req.method().clone();
    let wants_gzip = req
        .headers()
        .get(header::ACCEPT_ENCODING)
        .and_then(|v| v.to_str().ok())
        .is_some_and(|v| v.contains("gzip"));
    let mut out = client.request(method, url);
    for (name, value) in req.headers() {
        if matches!(
            name.as_str(),
            "host" | "authorization" | "content-length" | "accept-encoding"
        ) {
            continue;
        }
        out = out.header(name, value);
    }

    let body = match to_bytes(req.into_body(), MAX_BODY).await {
        Ok(b) => b,
        Err(e) => return (StatusCode::BAD_REQUEST, format!("invalid body: {e}")).into_response(),
    };
    if !body.is_empty() {
        out = out.body(body);
    }

    let resp = match out.send().await {
        Ok(r) => r,
        Err(e) => return (StatusCode::BAD_GATEWAY, format!("upstream error: {e}")).into_response(),
    };

    let status = resp.status();
    let headers = resp.headers().clone();
    let bytes = match resp.bytes().await {
        Ok(b) => b,
        Err(e) => {
            return (StatusCode::BAD_GATEWAY, format!("upstream read error: {e}")).into_response();
        }
    };

    let already_encoded = headers.contains_key(header::CONTENT_ENCODING);
    let content_type = headers
        .get(header::CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("");
    let compressible = content_type.starts_with("application/json")
        || content_type.starts_with("text/")
        || content_type.starts_with("application/javascript");

    let (payload, gzipped) = if wants_gzip && !already_encoded && compressible && bytes.len() > 1024
    {
        let mut enc = GzEncoder::new(Vec::new(), Compression::fast());
        if enc.write_all(&bytes).is_ok()
            && let Ok(compressed) = enc.finish()
        {
            (compressed, true)
        } else {
            (bytes.to_vec(), false)
        }
    } else {
        (bytes.to_vec(), false)
    };

    let mut builder = Response::builder().status(status);
    for (name, value) in &headers {
        if gzipped && matches!(name.as_str(), "content-length" | "transfer-encoding") {
            continue;
        }
        if let (Ok(n), Ok(v)) = (
            HeaderName::from_bytes(name.as_str().as_bytes()),
            HeaderValue::from_bytes(value.as_bytes()),
        ) {
            builder = builder.header(n, v);
        }
    }
    if gzipped {
        builder = builder
            .header(header::CONTENT_ENCODING, "gzip")
            .header(header::CONTENT_LENGTH, payload.len().to_string());
    }
    builder
        .body(Body::from(payload))
        .unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn load_map_reads_json_and_defaults_empty_when_missing() {
        let dir = std::env::temp_dir().join(format!("pc-remote-proxy-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("services.json");

        assert!(load_map(&path).unwrap().is_empty());

        std::fs::write(
            &path,
            r#"{"saambha": "https://127.0.0.1:8765", "igbot": "http://127.0.0.1:5000"}"#,
        )
        .unwrap();
        let map = load_map(&path).unwrap();
        assert_eq!(
            map.get("saambha").map(String::as_str),
            Some("https://127.0.0.1:8765")
        );
        assert_eq!(
            map.get("igbot").map(String::as_str),
            Some("http://127.0.0.1:5000")
        );
        let _ = std::fs::remove_dir_all(dir);
    }

    #[tokio::test]
    async fn unix_socket_upstream_exchanges_websocket_messages() {
        use axum::{Router, routing::get};
        use tokio::net::{TcpListener, UnixListener};
        let path = std::env::temp_dir().join(format!("pc-remote-{}.sock", std::process::id()));
        let listener = UnixListener::bind(&path).unwrap();
        let service = Router::new().route(
            "/input",
            get(|upgrade: WebSocketUpgrade| async move {
                upgrade.on_upgrade(|mut socket| async move {
                    let frame = socket.recv().await.unwrap().unwrap();
                    socket.send(frame).await.unwrap();
                })
            }),
        );
        let server = tokio::spawn(axum::serve(listener, service).into_future());
        let socket_path = path.clone();
        let proxy = Router::new().route(
            "/proxy/demo/input",
            get(move |upgrade| {
                unix_ws(
                    upgrade,
                    socket_path,
                    upstream_url("ws://localhost", "input", None),
                )
            }),
        );
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let gateway = tokio::spawn(axum::serve(listener, proxy).into_future());
        let exchange = async {
            let (mut client, _) =
                tokio_tungstenite::connect_async(format!("ws://{addr}/proxy/demo/input"))
                    .await
                    .unwrap();
            let event = TungMsg::Text("event".into());
            client.send(event.clone()).await.unwrap();
            assert_eq!(client.next().await.unwrap().unwrap(), event);
        };
        tokio::time::timeout(std::time::Duration::from_secs(5), exchange)
            .await
            .unwrap();
        gateway.abort();
        server.abort();
        std::fs::remove_file(path).unwrap();
    }

    #[test]
    fn upstream_and_ws_urls_format_cleanly() {
        assert_eq!(
            upstream_url("http://127.0.0.1:5000/", "monitor", Some("a=1")),
            "http://127.0.0.1:5000/monitor?a=1"
        );
        assert_eq!(
            to_ws_url("http://127.0.0.1:5000/ws"),
            "ws://127.0.0.1:5000/ws"
        );
        assert_eq!(
            to_ws_url("https://127.0.0.1:8765/ws"),
            "wss://127.0.0.1:8765/ws"
        );
    }
}
