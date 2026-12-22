# pc-remote

Lightweight LAN daemon and Android / Wear OS apps for controlling your Linux desktop over local Wi-Fi.

## What's in it

- **`src/daemon/`** — headless Rust daemon over HTTPS/TLS (`:8770`):
  - **Pairing & auth:** `GET /discover` for LAN scan, blocking `POST /pair` with a desktop `zenity` Allow / Deny dialog, SHA-256 bearer tokens in `~/.local/share/pc-remote/devices.json` (`0600`), and a 5-minute deny cooldown.
  - **Air mouse (`/mouse`):** virtual `uinput` mouse driven over WebSocket with separate button press/release for dragging and automatic button release on disconnect.
  - **Generic localhost proxy (`/services`, `/proxy/{service}/*`):** forwards HTTP (with `gzip` compression) and WebSockets to any local service listed in `~/.local/share/pc-remote/services.json`:
    ```json
    {
      "saambha": "https://127.0.0.1:8765",
      "igbot": "http://127.0.0.1:5000"
    }
    ```
    Local services stay bound to `127.0.0.1` with no LAN exposure of their own.

- **`src/android/`** — Android and Wear OS modules (all pinning `pc-remote`'s local CA):
  - `core/` — LAN discovery, TLS pairing, gyroscope air mouse (`AirMouse`, `Wheel`), and shared API client.
  - `mobile/` — phone air mouse + voice/command trigger (with system accent colors and Quick Settings tile).
  - `wear/` — Wear OS air mouse + crown scroll, Material 3 tile, and watch-face complication.
  - `igbot/` — mobile review inbox, reel playback, notifications, and live browser view over `/proxy/igbot/*`.

## Quick start

```bash
# 1. Generate local TLS certs and configure upstream services
mkdir -p ~/.local/share/pc-remote
./scripts/gen_certs.sh ~/.local/share/pc-remote

# 2. Build and install the daemon as a systemd user service
cd src/daemon && cargo build --release
ln -sf "$PWD/target/release/pc-remote" ~/.local/bin/pc-remote
cp ../../pc-remote.service ~/.config/systemd/user/
systemctl --user daemon-reload && systemctl --user enable --now pc-remote.service
```

### Build Android / Wear APKs

```bash
cd src/android
./gradlew :mobile:assembleDebug :wear:assembleDebug :igbot:assembleDebug
```

Install the APK you want with `adb install -r` (e.g. `mobile/build/outputs/apk/debug/mobile-debug.apk`), open it on the same Wi-Fi, and click **Allow** on the desktop prompt.
