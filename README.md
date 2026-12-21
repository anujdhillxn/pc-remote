# pc-remote

Personal LAN remote control for a Linux desktop from Android and Wear OS.

## Architecture

- **`src/daemon/`** — lightweight headless Rust daemon over HTTPS/TLS (`:8770`). Handles device pairing (`devices.json`), the virtual `uinput` touchpad WebSocket (`/mouse`), and localhost proxying to local services (`/saambha/*` → `127.0.0.1:8765`, `/igbot/*` → `127.0.0.1:5000`).
- **`src/android/`** — Android and Wear OS companion modules:
  - `core/` — LAN discovery, TLS pairing, touchpad & API client
  - `mobile/` — phone touchpad + voice/command remote
  - `wear/` — Wear OS touchpad + crown scroll + voice trigger
  - `igbot/` — mobile review inbox, notifications, and live browser view (extracted from `igbot`)

## Quick start

```bash
# Generate local TLS certs
mkdir -p ~/.local/share/pc-remote
./scripts/gen_certs.sh ~/.local/share/pc-remote

# Build & run the daemon
cd src/daemon && cargo run --release
```
