mod auth;
mod https;
mod networks;

use std::net::SocketAddr;
use std::path::PathBuf;
use std::sync::Arc;

use axum::extract::{ConnectInfo, State};
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Extension, Json, Router};
use serde_json::json;
use tokio::net::TcpListener;

use crate::auth::{Enrollment, Pairing, Refused};
use crate::https::ReachedAt;

pub struct AppState {
    pub pairing: Pairing,
    pub hostname: String,
    /// The networks new devices may pair on.
    pub networks: PathBuf,
}

async fn discover(State(state): State<Arc<AppState>>) -> Json<serde_json::Value> {
    Json(json!({ "service": "pc-remote", "name": state.hostname, "transport": "ssh-v2" }))
}

async fn pair(
    State(state): State<Arc<AppState>>,
    ConnectInfo(from): ConnectInfo<SocketAddr>,
    Extension(ReachedAt(at)): Extension<ReachedAt>,
    Json(body): Json<Enrollment>,
) -> Response {
    if !matches!(from.ip().to_canonical(),std::net::IpAddr::V4(v4) if v4.is_private())
        || !body.valid()
    {
        return StatusCode::BAD_REQUEST.into_response();
    }
    if !networks::allows(&state.networks, at.ip().to_canonical()).await {
        return (
            StatusCode::FORBIDDEN,
            Json(json!({ "detail": "Your PC doesn't pair new devices on this Wi-Fi. To allow it, run there: pc-remote allow \"<Wi-Fi name>\"" })),
        )
            .into_response();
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
        Ok(()) => Json(json!({ "host": host, "name": state.hostname })).into_response(),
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
    let networks = dir.join("networks");
    let args: Vec<String> = std::env::args().skip(1).collect();
    match args.iter().map(String::as_str).collect::<Vec<_>>()[..] {
        [] => {}
        ["allow", name] => {
            return networks::allow(&networks, name)
                .await
                .map_err(|e| format!("can't allow {name}: {e}"));
        }
        _ => return Err("usage: pc-remote [allow <Wi-Fi name>]".into()),
    }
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
    let state = Arc::new(AppState {
        pairing: Pairing::default(),
        hostname: hostname(),
        networks,
    });

    let app = routes(state);
    let tls = https::tls(&cert, &key)?;
    let addr = SocketAddr::from(([0, 0, 0, 0], port));
    let listener = TcpListener::bind(addr)
        .await
        .map_err(|e| format!("can't bind {addr}: {e}"))?;

    eprintln!("pc-remote listening on https://{addr}");
    https::serve(listener, tls, app).await;
    Ok(())
}

fn routes(state: Arc<AppState>) -> Router {
    Router::new()
        .route("/discover", get(discover))
        .route("/pair", post(pair))
        .layer(axum::extract::DefaultBodyLimit::max(2048))
        .with_state(state)
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::{body::Body, http::Request};
    use tower::ServiceExt;

    #[tokio::test]
    async fn discovery_only_advertises_ssh_pairing() {
        let app = routes(Arc::new(AppState {
            pairing: Pairing::default(),
            hostname: "test".into(),
            networks: "/nonexistent".into(),
        }));
        for path in ["/status", "/proxy/demo/test", "/commands"] {
            let req = Request::get(path).body(Body::empty()).unwrap();
            assert_eq!(
                app.clone().oneshot(req).await.unwrap().status(),
                StatusCode::NOT_FOUND
            );
        }
        let res = app
            .oneshot(Request::get("/discover").body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(res.status(), StatusCode::OK);
        let body = axum::body::to_bytes(res.into_body(), 1024).await.unwrap();
        assert_eq!(
            serde_json::from_slice::<serde_json::Value>(&body).unwrap(),
            json!({"name":"test","transport":"ssh-v2","service":"pc-remote"})
        );
    }

    #[tokio::test]
    async fn no_pairing_on_a_network_that_is_not_allowed() {
        let app = routes(Arc::new(AppState {
            pairing: Pairing::default(),
            hostname: "test".into(),
            networks: "/nonexistent".into(),
        }));
        let address = SocketAddr::from(([192, 168, 1, 2], 8770));
        let body = json!({ "name": "Phone", "ports": [5000], "key": auth::tests::key(), "nonce": "1".repeat(32) });
        let request = Request::post("/pair")
            .header("content-type", "application/json")
            .extension(ConnectInfo(address))
            .extension(ReachedAt(address))
            .body(Body::from(body.to_string()))
            .unwrap();
        let response = app.oneshot(request).await.unwrap();
        assert_eq!(response.status(), StatusCode::FORBIDDEN);
        let body = axum::body::to_bytes(response.into_body(), 1024)
            .await
            .unwrap();
        assert!(String::from_utf8_lossy(&body).contains("this Wi-Fi"));
    }
}
