//! Generic localhost reverse proxy backed by a configurable `service -> base_url` map (`services.json`).

use std::collections::BTreeMap;
use std::path::Path;
use std::sync::Arc;

use axum::Json;
use axum::body::{Body, to_bytes};
use axum::extract::{Path as AxumPath, Request, State};
use axum::http::{HeaderName, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Response};
use serde_json::json;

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

pub async fn list_services(State(state): State<Arc<AppState>>) -> Json<serde_json::Value> {
    let names: Vec<&String> = state.proxies.keys().collect();
    Json(json!({ "services": names }))
}

pub async fn forward_root(
    State(state): State<Arc<AppState>>,
    AxumPath(service): AxumPath<String>,
    req: Request,
) -> Response {
    forward_service(&state, &service, "", req).await
}

pub async fn forward_path(
    State(state): State<Arc<AppState>>,
    AxumPath((service, path)): AxumPath<(String, String)>,
    req: Request,
) -> Response {
    forward_service(&state, &service, &path, req).await
}

async fn forward_service(state: &AppState, service: &str, path: &str, req: Request) -> Response {
    let Some(base) = state.proxies.get(service) else {
        return (StatusCode::NOT_FOUND, format!("unknown service: {service}")).into_response();
    };
    forward(&state.client, base, path, req).await
}

async fn forward(client: &reqwest::Client, base: &str, path: &str, req: Request) -> Response {
    let method = req.method().clone();
    let query = req
        .uri()
        .query()
        .map(|q| format!("?{q}"))
        .unwrap_or_default();
    let suffix = path.trim_start_matches('/');
    let url = if suffix.is_empty() {
        format!("{}{}", base.trim_end_matches('/'), query)
    } else {
        format!("{}/{}{}", base.trim_end_matches('/'), suffix, query)
    };

    let mut out = client.request(method, &url);
    for (name, value) in req.headers() {
        if matches!(name.as_str(), "host" | "authorization" | "content-length") {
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
        Err(e) => return (StatusCode::BAD_GATEWAY, format!("upstream read error: {e}")).into_response(),
    };

    let mut builder = Response::builder().status(status);
    for (name, value) in &headers {
        if let (Ok(n), Ok(v)) = (
            HeaderName::from_bytes(name.as_str().as_bytes()),
            HeaderValue::from_bytes(value.as_bytes()),
        ) {
            builder = builder.header(n, v);
        }
    }
    builder
        .body(Body::from(bytes))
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
        assert_eq!(map.get("saambha").map(String::as_str), Some("https://127.0.0.1:8765"));
        assert_eq!(map.get("igbot").map(String::as_str), Some("http://127.0.0.1:5000"));
        let _ = std::fs::remove_dir_all(dir);
    }
}
