# PC Remote

PC Remote gives apps on your phone or watch SSH access to services on your
desktop's loopback. It finds the desktop on Wi-Fi and pairs each **device** once,
for a list of ports. What runs on a port, its protocol and its own access checks
belong to the app that uses it.

| Part | What it does |
| --- | --- |
| `src/daemon` | Answers discovery and pairing requests on the desktop |
| `scripts/ssh` | The SSH endpoint, and the root helper that records approved devices |
| `src/android/app` | The PC Remote app: holds the device's key and decides which app gets which port |
| `src/android/core` | The library other apps use to ask it for a connection |

## Using it from an app

Include `src/android` as a Gradle composite build and depend on
`com.pcremote:core:local`. Declare the port in the app's manifest:

```xml
<meta-data android:name="com.pcremote.PORT" android:value="12345" />
```

```kotlin
val session = PcRemote.forPort(context, 12345).session
session.connect { code -> show(code) }           // finds the desktop, pairs if needed
session.withTunnel { sockets -> /* a SocketFactory, e.g. for OkHttp */ }
val tunnel = session.openTunnel()                // for a connection that lasts
```

Connect to `127.0.0.1:12345` through those sockets, and give OkHttp an empty
connection pool.

## Connection and access

1. The PC Remote app tries the desktop's last address, then Avahi
   (`_pc-remote._tcp`), then the local IPv4 subnet. Only a desktop trusted by the CA
   bundled in the APK can answer (HTTPS port 8770). Keep the CA private key private.
2. The app generates an Android Keystore key for the device and asks for the ports of
   every installed app that needs one. Compare the six digits on **both** screens, and
   the ports. Clicking Allow opens the desktop's Polkit administrator prompt. Neither
   the daemon nor the phone collects the administrator password. A denied request has a
   five-minute cooldown for that IP. The desktop refuses to pair on a network that isn't
   in its list (see below); paired devices connect on any network they share with it.
3. A root-owned helper writes the key, its ports and the device's name to
   `/etc/pc-remote/authorized_keys`. Pairing again replaces the device's ports, and
   needs fresh approval. So does an app installed later with a new port.
4. The app pins the SSH host key it got while pairing and reconnects with SSH alone, to
   the dedicated `pc-remote` account on Wi-Fi port 2222. There is no shell or SFTP.

The desktop only knows devices: OpenSSH enforces each one's ports. The PC Remote app
decides within the device. It serves only apps signed with its own key, which Android
vouches for, gives each the port it declares, and can turn any of them off. The name a
device gives while pairing isn't verified, so approve only a request you just started.

## Upgrading from the gateway

Earlier versions relayed HTTP through the daemon (`services.json`, bearer tokens,
port 8771) and paired each app. The two don't mix: upgrade the daemon, the files below
and every app together, install the PC Remote app on each device and pair it. Keep the
CA and host key, and don't run the installer again.

```sh
sudo install -o root -g root -m 0755 scripts/ssh/pc-remote-grant /usr/local/libexec/
sudo install -o root -g root -m 0644 scripts/ssh/com.pcremote.pair-device.policy /usr/share/polkit-1/actions/
sudo install -o root -g root -m 0644 scripts/ssh/sshd_config /etc/pc-remote/
sudo install -d -m 0755 /run/sshd
sudo /usr/sbin/sshd -t -f /etc/pc-remote/sshd_config
(cd src/daemon && cargo build --release --locked --target-dir target/ssh-stage)
systemctl --user restart pc-remote.service
```

Then revoke the old keys, all with `permitopen="127.0.0.1:8771"`, and delete
`services.json`.

## Build and deploy

From the repository root, preserve the existing CA on upgrades:

```sh
dir="$HOME/.local/share/pc-remote"
mkdir -p "$dir"
./scripts/gen_certs.sh "$dir"
# Build separately from the running binary.
(cd src/daemon && cargo build --release --locked --target-dir target/ssh-stage)
(cd src/android && ./gradlew testMobileDebugUnitTest :core:testDebugUnitTest assembleDebug)
```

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

The build puts the public CA from `~/.local/share/pc-remote/ca.pem`, or
`PC_REMOTE_CA_FILE`, in the PC Remote app. Install it from
`src/android/app/build/outputs/apk/{mobile,wear}/debug/`, then the apps that use it,
signed with the same key. Allow your Wi-Fi (see below), open PC Remote on it and tap Pair.

## Networks to pair on

`pc-remote allow "<Wi-Fi name>"` lets new devices pair on a network saved in
NetworkManager. The list starts empty. It's `~/.local/share/pc-remote/networks`; delete a
line to take one off. It goes by the saved connection, password included, so another
network with the same name doesn't count.

## Revocation and tests

List fingerprints with `ssh-keygen -lf /etc/pc-remote/authorized_keys`. To revoke
one, use `pkexec /usr/local/libexec/pc-remote-grant revoke SHA256:…` with its full
fingerprint. Connections already open stay open until
`sudo systemctl stop 'pc-remote-ssh@*.service'`. To stop remote SSH access entirely:

```sh
sudo systemctl disable --now pc-remote-ssh.socket
sudo systemctl stop 'pc-remote-ssh@*.service'
```

Run `cargo test --locked` under `src/daemon`, `python3 scripts/ssh/test_grant.py`
from the root, and `./gradlew testMobileDebugUnitTest :core:testDebugUnitTest` under `src/android`.
For the SSH integration test set `PC_TEST_PYTHON` to a Python interpreter with
`asyncssh` installed; it runs a synthetic loopback-only SSH server, not the
desktop or actual phone. Without it the integration test is skipped.
