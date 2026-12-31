//! Serving the API over HTTPS: the certificate, the connections, each in a task of its own.

use std::net::SocketAddr;
use std::path::Path;
use std::sync::Arc;
use std::time::Duration;

use axum::Router;
use axum::extract::ConnectInfo;
use hyper_util::rt::TokioIo;
use hyper_util::service::TowerToHyperService;
use tokio::io::{AsyncRead, AsyncWrite};
use tokio::net::TcpListener;
use tokio_rustls::TlsAcceptor;
use tokio_rustls::rustls::ServerConfig;
use tokio_rustls::rustls::pki_types::pem::PemObject;
use tokio_rustls::rustls::pki_types::{CertificateDer, PrivateKeyDer};
use tower::ServiceExt;

/// HTTPS with the server's certificate and key (PEM files).
pub fn tls(cert_file: &Path, key_file: &Path) -> Result<TlsAcceptor, String> {
    let certs = CertificateDer::pem_file_iter(cert_file)
        .and_then(Iterator::collect::<Result<Vec<_>, _>>)
        .map_err(|e| format!("Can't read the certificate {}: {e}", cert_file.display()))?;
    let key = PrivateKeyDer::from_pem_file(key_file)
        .map_err(|e| format!("Can't read the key {}: {e}", key_file.display()))?;
    // This build enables only the rustls ring provider.
    #[allow(deprecated)]
    let provider = Arc::new(tokio_rustls::rustls::crypto::ring::default_provider());
    let config = ServerConfig::builder_with_provider(provider)
        .with_safe_default_protocol_versions()
        .and_then(|config| config.with_no_client_auth().with_single_cert(certs, key))
        .map_err(|e| format!("Can't serve HTTPS: {e}"))?;
    Ok(TlsAcceptor::from(Arc::new(config)))
}

/// Serves [app] over HTTPS on [listener], each connection in a task of its own.
pub async fn serve(listener: TcpListener, tls: TlsAcceptor, app: Router) {
    loop {
        let (tcp, from) = match listener.accept().await {
            Ok(connection) => connection,
            Err(e) => {
                log::warn!("Can't take a connection: {e}");
                tokio::time::sleep(Duration::from_millis(100)).await;
                continue;
            }
        };
        let Ok(at) = tcp.local_addr() else { continue };
        let (tls, app) = (tls.clone(), app.clone());
        tokio::spawn(async move {
            // A client that never finishes the handshake (or doesn't trust our CA) is let go.
            if let Ok(Ok(stream)) =
                tokio::time::timeout(Duration::from_secs(10), tls.accept(tcp)).await
            {
                serve_connection(stream, from, at, app).await;
            }
        });
    }
}

/// This computer's address on the network a request came through.
#[derive(Clone, Copy)]
pub struct ReachedAt(pub SocketAddr);

/// Serves [app] on one connection from [from] to [at], for discovery or pairing.
pub async fn serve_connection(
    io: impl AsyncRead + AsyncWrite + Unpin + Send + 'static,
    from: SocketAddr,
    at: SocketAddr,
    app: Router,
) {
    let app = app.map_request(move |mut request: hyper::Request<hyper::body::Incoming>| {
        request.extensions_mut().insert(ConnectInfo(from));
        request.extensions_mut().insert(ReachedAt(at));
        request
    });
    let served = hyper::server::conn::http1::Builder::new()
        .serve_connection(TokioIo::new(io), TowerToHyperService::new(app))
        .await;
    if let Err(e) = served {
        log::debug!("Connection from {from} ended: {e}");
    }
}
