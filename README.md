# PC Remote

PC Remote owns discovery, pairing, permissions, SSH and the HTTP/WebSocket
gateway. It does not implement desktop commands or inject pointer events.
The Android library in `src/android/core` is consumed by the local igbot app
and by the Android builds in `air-mouse/src/android` and `saambha/src/android`.
Both use Gradle composite builds, not copied sources or a published AAR:
`implementation("com.pcremote:core:local")` resolves to this build's `:core`.
The app chooses a service with `PcRemote.forService(context, service)`.
Each app packages the public discovery CA from `PC_REMOTE_CA_FILE` or
`~/.local/share/pc-remote/ca.pem`; never bundle a private key.

## Connection and permissions

1. The app tries its saved address, then Avahi (`_pc-remote._tcp`), then the local
   IPv4 subnet. Only a server trusted by the CA bundled in the APK can answer
   discovery and enroll devices (HTTPS port 8770). Keep the CA private key private.
2. On first use each app generates an Android Keystore key. Compare the six digits
   on **both** screens and the requested access. Deny unexpected requests. Clicking
   Allow opens the desktop's Polkit administrator prompt. Neither the daemon nor
   the phone collects the administrator password. A denied request has a five-minute
   cooldown for that IP.
3. A root-owned helper writes a restricted public key and a hash of a random
   scoped token to `/etc/pc-remote/authorized_keys`. Re-enrolling a key replaces
   its grant, including when changing scope, and requires fresh approval.
   The apps have separate identities even on the same phone.
4. The app pins the SSH host key received during enrollment. Subsequent requests use
   public-key SSH to the dedicated `pc-remote` account on Wi-Fi port 2222.
   Only direct forwarding to the daemon's loopback endpoint `127.0.0.1:8771`
   is allowed. There is no phone listening port, shell or SFTP. Each HTTP request
   and WebSocket handshake also needs the current token. No automatic downgrade.

| Client | Grant | Routes besides /status |
| --- | --- | --- |
| igbot | igbot | /proxy/igbot (including account actions, review, media and live view) |
| Saambha phone / watch | saambha | /proxy/saambha |
| Air Mouse phone / watch | air-mouse | /proxy/air-mouse |

## Migrating from combined control

Upgrade the daemon, grant helper and clients together. The split gateway does
not accept the combined `control` permission. Schedule downtime; do not run the
fresh SSH installer again. Keep the existing CA and host keys. Back up the
installed binaries and configuration, build all three repositories, install
the Air Mouse user service (see that repo), and add its mapping below.
Update the root-owned helper with
`sudo install -o root -g root -m 0755 scripts/ssh/pc-remote-grant /usr/local/libexec/pc-remote-grant`.
Switch to the new daemon and restart the user service. Install the two
Saambha app updates and the separate Air Mouse APKs. Pair each on both
devices, matching service and code before approving. Re-pairing Saambha with
its existing key replaces its old grant. Revoke any leftover legacy SSH keys.
The igbot grant and the Saambha desktop app need no changes.

## Build and deploy

From the repository root, preserve the existing CA on upgrades:

```sh
dir="$HOME/.local/share/pc-remote"
mkdir -p "$dir"
./scripts/gen_certs.sh "$dir"
# Configure services.json as below. Build separately from the running binary.
(cd src/daemon && cargo build --release --locked --target-dir target/ssh-stage)
(cd src/android && ./gradlew testDebugUnitTest assembleDebug)
```

Example `~/.local/share/pc-remote/services.json` (keep upstreams bound to loopback):

```json
{
  "air-mouse": "unix-ws:air-mouse/desktop.sock",
  "saambha": "https://127.0.0.1:8765",
  "igbot": "http://127.0.0.1:5000"
}
```

A `unix-ws:` upstream is a WebSocket service under the user's
`$XDG_RUNTIME_DIR`. Use a private runtime directory. Only configure trusted
local services. Omit mappings for uninstalled services.

**Review before running**: `scripts/ssh/install.sh` is for a fresh Pop!_OS/Ubuntu
machine without an SSH server. It needs Avahi, zenity, pkexec and an active desktop
Polkit agent. It masks the distro's general SSH service and socket, installs
OpenSSH, creates a dedicated system user and host key, installs the Polkit policy
and helper, activates the Wi-Fi socket and advertises discovery. It refuses an
existing SSH installation; integrate the files manually on such systems.
Use your actual Wi-Fi interface instead of `wlo1`. The setup requires sudo;
normal pairing uses Polkit.

```sh
./scripts/ssh/install.sh wlo1
mkdir -p ~/.local/bin ~/.config/systemd/user
ln -sfn "$PWD/src/daemon/target/ssh-stage/release/pc-remote" ~/.local/bin/pc-remote
cp pc-remote.service ~/.config/systemd/user/
systemctl --user daemon-reload
systemctl --user enable pc-remote.service
systemctl --user restart pc-remote.service
```

Install igbot from `src/android/igbot/build/outputs/apk/debug/` and the other APKs from their repos
on the appropriate devices. Launch each app on the same Wi-Fi to pair it.
Test the mouse, voice commands, inbox, and live view before removing old builds.

## Revocation and tests

List fingerprints with `ssh-keygen -lf /etc/pc-remote/authorized_keys`. To revoke
one, use `pkexec /usr/local/libexec/pc-remote-grant revoke SHA256:…` with its full
fingerprint. Restart the user daemon to also close already-open WebSockets
(`systemctl --user restart pc-remote.service`). To stop remote SSH access entirely,
disable the socket and stop active connections:

```sh
sudo systemctl disable --now pc-remote-ssh.socket
sudo systemctl stop 'pc-remote-ssh@*.service'
```

Run `cargo test --locked` under `src/daemon`, `python3 scripts/ssh/test_grant.py`
from the root, and `./gradlew testDebugUnitTest` under `src/android`.
For the SSH integration test set `PC_TEST_PYTHON` to a Python interpreter with
`asyncssh` installed; it runs a synthetic loopback-only SSH server, not the
desktop or actual phone. Without it the integration test is skipped.
