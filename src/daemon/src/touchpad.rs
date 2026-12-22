//! WebSocket touchpad: moves, clicks, and scrolls a virtual uinput mouse on the desktop.

use std::net::{IpAddr, SocketAddr};
use std::sync::Arc;
use std::time::{Duration, Instant};

use axum::extract::ws::{CloseFrame, Message, WebSocket, WebSocketUpgrade};
use axum::extract::{ConnectInfo, State};
use axum::response::Response;
use serde_json::Value;

use crate::AppState;
use crate::mouse::{Mouse, Pacer, Player, VirtualMouse};

pub async fn touchpad(
    State(_state): State<Arc<AppState>>,
    ConnectInfo(from): ConnectInfo<SocketAddr>,
    upgrade: WebSocketUpgrade,
) -> Response {
    upgrade.on_upgrade(move |socket| move_the_mouse(from.ip().to_canonical(), socket))
}

fn describe(error: &std::io::Error) -> String {
    let text = error.to_string();
    text.split(" (os error").next().unwrap_or(&text).to_string()
}

async fn move_the_mouse(from: IpAddr, mut socket: WebSocket) {
    let mut player = match VirtualMouse::open(std::path::Path::new("/dev/uinput"), "pc-remote mouse") {
        Ok(mouse) => Player::new(Box::new(mouse) as Box<dyn Mouse>),
        Err(e) => {
            log::warn!("MOUSE: can't make a mouse: {e}");
            let close = CloseFrame {
                code: 1011,
                reason: format!("Can't control the mouse: {}", describe(&e)).into(),
            };
            let _ = socket.send(Message::Close(Some(close))).await;
            return;
        }
    };
    log::info!("MOUSE: {from} connected");
    let start = Instant::now();
    let mut pacer = Pacer::new(0.25, 0.1);
    let (moves, mut to_play) = tokio::sync::mpsc::unbounded_channel::<(f64, Value)>();
    let receiving = tokio::spawn(async move {
        while let Some(Ok(message)) = socket.recv().await {
            let Message::Text(text) = message else { continue };
            let Ok(message) = serde_json::from_str::<Value>(&text) else { continue };
            let arrived = start.elapsed().as_secs_f64();
            let play_at = message["t"]
                .as_f64()
                .map_or(arrived, |happened| pacer.play_at(happened / 1000.0, arrived));
            let _ = moves.send((play_at, message));
        }
    });
    while let Some((play_at, message)) = to_play.recv().await {
        tokio::time::sleep_until((start + Duration::from_secs_f64(play_at.max(0.0))).into()).await;
        if let Err(e) = player.play(&message) {
            log::warn!("MOUSE: {e}");
        }
    }
    let _ = receiving.await;
    log::info!("MOUSE: {from} disconnected");
}
