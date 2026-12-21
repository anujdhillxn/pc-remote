mod auth;
mod https;
mod mouse;
mod proxy;
mod touchpad;

use std::net::SocketAddr;
use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;

use axum::extract::{ConnectInfo, Request, State};
use axum::http::{StatusCode, header};
use axum::middleware::{self, Next};
use axum::response::{IntoResponse, Response};
use axum::routing::{any, get, post};
use axum::{Json, Router};
use serde::Deserialize;
use serde_json::json;
use tokio::net::TcpListener;

use crate::auth::{DeviceRegistry, Pairing, Refused, bearer_token, is_local, notify_send_prompt};
use crate::proxy::ProxyMap;

pub struct AppState {
    pub pairing: Pairing,
    pub client: reqwest::Client,
    pub proxies: ProxyMap,
    pub hostname: String,
}

#[derive(Deserialize)]
struct PairRequest {
    #[serde(default)]
    name: String,
}

async fn discover(State(state): State<Arc<AppState>>) -> Json<serde_json::Value> {
    Json(json!({ "service": "pc-remote", "name": state.hostname }))
}

async fn status() -> Json<serde_json::Value> {
    Json(json!({ "status": "ok", "service": "pc-remote" }))
}

async fn pair(
    State(state): State<Arc<AppState>>,
    ConnectInfo(from): ConnectInfo<SocketAddr>,
    Json(body): Json<PairRequest>,
) -> Response {
    let ip = from.ip().to_canonical().to_string();
    match state.pairing.request(&ip, body.name.trim()).await {
        Ok(token) => Json(json!({ "token": token, "name": state.hostname })).into_response(),
        Err(Refused::Busy) => (StatusCode::TOO_MANY_REQUESTS, Json(json!({ "detail": "Another device is awaiting approval" }))).into_response(),
        Err(Refused::Denied) => (StatusCode::FORBIDDEN, Json(json!({ "detail": "Denied on the desktop" }))).into_response(),
    }
}

async fn require_auth(
    State(state): State<Arc<AppState>>,
    ConnectInfo(from): ConnectInfo<SocketAddr>,
    req: Request,
    next: Next,
) -> Response {
    if is_local(from.ip()) {
        return next.run(req).await;
    }
    let header_token = req
        .headers()
        .get(header::AUTHORIZATION)
        .and_then(|v| v.to_str().ok())
        .and_then(|s| bearer_token(Some(s)));
    if state.pairing.is_valid(header_token) {
        return next.run(req).await;
    }
    (StatusCode::UNAUTHORIZED, Json(json!({ "detail": "Not paired" }))).into_response()
}

fn data_dir() -> PathBuf {
    std::env::var_os("PC_REMOTE_DATA_DIR")
        .map(PathBuf::from)
        .unwrap_or_else(|| {
            let home = std::env::var_os("HOME").map(PathBuf::from).unwrap_or_else(|| PathBuf::from("."));
            home.join(".local/share/pc-remote")
        })
}

fn hostname() -> String {
    std::fs::read_to_string("/proc/sys/kernel/hostname")
        .map(|s| s.trim().to_string())
        .unwrap_or_else(|_| "linux".into())
}

#[tokio::main]
async fn main() -> Result<(), String> {
    let dir = data_dir();
    let port: u16 = std::env::var("PC_REMOTE_PORT")
        .ok()
        .and_then(|p| p.parse().ok())
        .unwrap_or(8770);
    let cert = std::env::var_os("PC_REMOTE_CERT_FILE")
        .map(PathBuf::from)
        .unwrap_or_else(|| dir.join("cert.pem"));
    let key = std::env::var_os("PC_REMOTE_KEY_FILE")
        .map(PathBuf::from)
        .unwrap_or_else(|| dir.join("key.pem"));
    let devices = dir.join("devices.json");
    let services_file = std::env::var_os("PC_REMOTE_SERVICES_FILE")
        .map(PathBuf::from)
        .unwrap_or_else(|| dir.join("services.json"));

    let proxies = proxy::load_map(&services_file)?;

    let client = reqwest::Client::builder()
        .danger_accept_invalid_certs(true)
        .build()
        .map_err(|e| format!("can't build HTTP client: {e}"))?;

    let state = Arc::new(AppState {
        pairing: Pairing::new(
            DeviceRegistry::new(devices),
            notify_send_prompt(Duration::from_secs(60)),
            Duration::from_secs(300),
        ),
        client,
        proxies,
        hostname: hostname(),
    });

    let authed = Router::new()
        .route("/status", get(status))
        .route("/mouse", get(touchpad::touchpad))
        .route("/services", get(proxy::list_services))
        .route("/proxy/{service}", any(proxy::forward_root))
        .route("/proxy/{service}/{*path}", any(proxy::forward_path))
        .route_layer(middleware::from_fn_with_state(state.clone(), require_auth));

    let app = Router::new()
        .route("/discover", get(discover))
        .route("/pair", post(pair))
        .merge(authed)
        .with_state(state);

    let tls = https::tls(&cert, &key)?;
    let addr = SocketAddr::from(([0, 0, 0, 0], port));
    let listener = TcpListener::bind(addr)
        .await
        .map_err(|e| format!("can't bind {addr}: {e}"))?;

    eprintln!("pc-remote listening on https://{addr}");
    https::serve(listener, tls, app).await;
    Ok(())
}
