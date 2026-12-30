mod auth;
mod https;
mod proxy;

use std::net::SocketAddr;
use std::path::PathBuf;
use std::sync::Arc;

use axum::extract::{ConnectInfo, Request, State};
use axum::http::{StatusCode, header};
use axum::middleware::{self, Next};
use axum::response::{IntoResponse, Response};
use axum::routing::{any, get, post};
use axum::{Json, Router};
use serde_json::json;
use tokio::net::TcpListener;

use crate::auth::{Enrollment, Pairing, Refused};
use crate::proxy::ProxyMap;

pub struct AppState {
    pub pairing: Pairing,
    pub client: reqwest::Client,
    pub proxies: ProxyMap,
    pub hostname: String,
}

async fn discover(State(state): State<Arc<AppState>>) -> Json<serde_json::Value> {
    Json(json!({ "service": "pc-remote", "name": state.hostname, "transport": "ssh-v1" }))
}

async fn status() -> Json<serde_json::Value> {
    Json(json!({ "status": "ok", "service": "pc-remote" }))
}

async fn pair(
    State(state): State<Arc<AppState>>,
    ConnectInfo(from): ConnectInfo<SocketAddr>,
    Json(body): Json<Enrollment>,
) -> Response {
    if !matches!(from.ip().to_canonical(),std::net::IpAddr::V4(v4) if v4.is_private())
        || !body.valid()
    {
        return StatusCode::BAD_REQUEST.into_response();
    }
    let Ok(key) = tokio::fs::read_to_string("/etc/pc-remote/host_key.pub").await else {
        return StatusCode::SERVICE_UNAVAILABLE.into_response();
    };
    let Some(host) = key
        .strip_prefix("ecdsa-sha2-nistp256 ")
        .and_then(|s| s.split_ascii_whitespace().next())
    else {
        return StatusCode::SERVICE_UNAVAILABLE.into_response();
    };
    let ip = from.ip().to_string();
    match state.pairing.request(&ip, &body).await {
        Ok(token) => {
            Json(json!({ "token": token, "host": host, "name": state.hostname })).into_response()
        }
        Err(Refused::Busy) => (
            StatusCode::TOO_MANY_REQUESTS,
            Json(json!({ "detail": "Another device is awaiting approval" })),
        )
            .into_response(),
        Err(Refused::Denied) => (
            StatusCode::FORBIDDEN,
            Json(json!({ "detail": "Denied on the desktop" })),
        )
            .into_response(),
    }
}

async fn require_auth(req: Request, next: Next) -> Response {
    let header = req
        .headers()
        .get(header::AUTHORIZATION)
        .and_then(|v| v.to_str().ok());
    if auth::authorized(header, req.uri().path()).await {
        return next.run(req).await;
    }
    (
        StatusCode::UNAUTHORIZED,
        Json(json!({ "detail": "Not paired" })),
    )
        .into_response()
}

fn data_dir() -> PathBuf {
    std::env::var_os("PC_REMOTE_DATA_DIR")
        .map(PathBuf::from)
        .unwrap_or_else(|| {
            let home = std::env::var_os("HOME")
                .map(PathBuf::from)
                .unwrap_or_else(|| PathBuf::from("."));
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
    let services_file = std::env::var_os("PC_REMOTE_SERVICES_FILE")
        .map(PathBuf::from)
        .unwrap_or_else(|| dir.join("services.json"));

    let proxies = proxy::load_map(&services_file)?;

    let client = reqwest::Client::builder()
        .no_proxy()
        .redirect(reqwest::redirect::Policy::none())
        .danger_accept_invalid_certs(true)
        .build()
        .map_err(|e| format!("can't build HTTP client: {e}"))?;

    let state = Arc::new(AppState {
        pairing: Pairing::default(),
        client,
        proxies,
        hostname: hostname(),
    });

    let (app, authed) = routers(state);
    let tls = https::tls(&cert, &key)?;
    let addr = SocketAddr::from(([0, 0, 0, 0], port));
    let listener = TcpListener::bind(addr)
        .await
        .map_err(|e| format!("can't bind {addr}: {e}"))?;

    eprintln!("pc-remote listening on https://{addr}");
    let local = TcpListener::bind(("127.0.0.1", 8771))
        .await
        .map_err(|e| e.to_string())?;
    tokio::select! {
        _ = https::serve(listener, tls, app) => {},
        result = axum::serve(local, authed).into_future() => result.map_err(|e|e.to_string())?,
    }
    Ok(())
}

fn routers(state: Arc<AppState>) -> (Router, Router) {
    let authed = Router::new()
        .route("/status", get(status))
        .route("/proxy/{service}", any(proxy::forward_root))
        .route("/proxy/{service}/{*path}", any(proxy::forward_path))
        .route_layer(middleware::from_fn(require_auth))
        .with_state(state.clone());

    let app = Router::new()
        .route("/discover", get(discover))
        .route("/pair", post(pair))
        .layer(axum::extract::DefaultBodyLimit::max(2048))
        .with_state(state);

    (app, authed)
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::body::Body;
    use tower::ServiceExt;

    #[tokio::test]
    async fn enrollment_and_gateway_have_disjoint_routes() {
        let (lan, local) = routers(Arc::new(AppState {
            pairing: Pairing::default(),
            client: reqwest::Client::new(),
            proxies: ProxyMap::new(),
            hostname: "test".into(),
        }));
        for path in [
            "/status",
            "/proxy/air-mouse/mouse",
            "/proxy/saambha/commands",
            "/proxy/igbot/accounts",
        ] {
            let request = || Request::get(path).body(Body::empty()).unwrap();
            assert_eq!(
                lan.clone().oneshot(request()).await.unwrap().status(),
                StatusCode::NOT_FOUND
            );
            assert_eq!(
                local.clone().oneshot(request()).await.unwrap().status(),
                StatusCode::UNAUTHORIZED
            );
        }
        let discover = || Request::get("/discover").body(Body::empty()).unwrap();
        assert_eq!(
            lan.oneshot(discover()).await.unwrap().status(),
            StatusCode::OK
        );
        assert_eq!(
            local.oneshot(discover()).await.unwrap().status(),
            StatusCode::NOT_FOUND
        );
    }
}
