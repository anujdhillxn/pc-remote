//! Localhost reverse proxy forwarding paired LAN requests to local services (Saambha, igbot).

use std::sync::Arc;

use axum::body::{Body, to_bytes};
use axum::extract::{Path, Request, State};
use axum::http::{HeaderName, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Response};

use crate::AppState;

const MAX_BODY: usize = 32 * 1024 * 1024;

pub async fn to_saambha(
    State(state): State<Arc<AppState>>,
    Path(path): Path<String>,
    req: Request,
) -> Response {
    forward(&state.client, &state.saambha_url, &path, req).await
}

pub async fn to_igbot(
    State(state): State<Arc<AppState>>,
    Path(path): Path<String>,
    req: Request,
) -> Response {
    forward(&state.client, &state.igbot_url, &path, req).await
}

async fn forward(client: &reqwest::Client, base: &str, path: &str, req: Request) -> Response {
    let method = req.method().clone();
    let query = req
        .uri()
        .query()
        .map(|q| format!("?{q}"))
        .unwrap_or_default();
    let url = format!("{}/{}{}", base.trim_end_matches('/'), path.trim_start_matches('/'), query);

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
    builder.body(Body::from(bytes)).unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response())
}
