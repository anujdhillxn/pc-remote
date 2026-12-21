mod auth;
mod https;
mod mouse;
mod proxy;
mod touchpad;

use std::net::SocketAddr;
use std::path::PathBuf;
use std::sync::Arc;

use axum::extract::{ConnectInfo, Path, Request, State};
use axum::http::{StatusCode, header};
use axum::middleware::{self, Next};
use axum::response::{IntoResponse, Response};
use axum::routing::{any, get, post};
use axum::{Json, Router};
use serde::Deserialize;
use serde_json::json;
use tokio::net::TcpListener;

use crate::auth::{DeviceRegistry, Pairing, bearer_token, is_local};
use crate::proxy::ProxyMap;

pub struct AppState {
    pub pairing: Pairing,
    pub client: reqwest::Client,
    pub proxies: ProxyMap,
}

#[derive(Deserialize)]
struct PairRequest {
    name: String,
}

async fn status() -> Json<serde_json::Value> {
    Json(json!({ "status": "ok", "service": "pc-remote" }))
}

async fn request_pair(
    State(state): State<Arc<AppState>>,
    ConnectInfo(from): ConnectInfo<SocketAddr>,
    Json(body): Json<PairRequest>,
) -> Json<serde_json::Value> {
    let ip = from.ip().to_canonical().to_string();
    let id = state.pairing.start(body.name.clone(), ip.clone());
    log::info!("PAIR: pending request {id} from {} ({ip})", body.name);
    Json(json!({ "id": id, "status": "pending" }))
}

async fn pair_status(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
) -> Response {
    match state.pairing.status(&id) {
        Some(s) => Json(s).into_response(),
        None => StatusCode::NOT_FOUND.into_response(),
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
    StatusCode::UNAUTHORIZED.into_response()
}

fn data_dir() -> PathBuf {
    std::env::var_os("PC_REMOTE_DATA_DIR")
        .map(PathBuf::from)
        .unwrap_or_else(|| {
            let home = std::env::var_os("HOME").map(PathBuf::from).unwrap_or_else(|| PathBuf::from("."));
            home.join(".local/share/pc-remote")
        })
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
        pairing: Pairing::new(DeviceRegistry::new(devices)),
        client,
        proxies,
    });

    let authed = Router::new()
        .route("/mouse", get(touchpad::touchpad))
        .route("/services", get(proxy::list_services))
        .route("/proxy/{service}", any(proxy::forward_root))
        .route("/proxy/{service}/{*path}", any(proxy::forward_path))
        .route_layer(middleware::from_fn_with_state(state.clone(), require_auth));

    let app = Router::new()
        .route("/status", get(status))
        .route("/pair", post(request_pair))
        .route("/pair/{id}", get(pair_status))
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
