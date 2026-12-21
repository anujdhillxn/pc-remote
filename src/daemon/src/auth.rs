//! Device pairing and bearer-token authentication.
//!
//! `POST /pair` asks on the desktop via `notify-send --action` (or a custom prompter in tests),
//! holding the request open up to `approval_timeout`. Approved devices get a 32-byte base64url token
//! whose SHA-256 hash is stored in `devices.json` (`0600`). Denied IPs are cooled down for `deny_cooldown`.

use std::collections::{BTreeMap, HashMap};
use std::future::Future;
use std::io::Read;
use std::net::IpAddr;
use std::os::unix::fs::PermissionsExt;
use std::path::PathBuf;
use std::pin::Pin;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use ring::digest::{SHA256, digest};
use serde::{Deserialize, Serialize};
use tokio::process::Command;

pub type BoxFuture<T> = Pin<Box<dyn Future<Output = T> + Send>>;
pub type Ask = Box<dyn Fn(String, String) -> BoxFuture<bool> + Send + Sync>;

pub fn is_local(ip: IpAddr) -> bool {
    ip.to_canonical() == IpAddr::from([127, 0, 0, 1]) || (ip.is_loopback() && ip.is_ipv6())
}

pub fn bearer_token(authorization: Option<&str>) -> Option<&str> {
    let auth = authorization?;
    auth.get(..7)
        .filter(|scheme| scheme.eq_ignore_ascii_case("bearer "))
        .map(|_| auth[7..].trim())
}

fn sha256_hex(input: &str) -> String {
    let d = digest(&SHA256, input.as_bytes());
    let mut out = String::with_capacity(64);
    for b in d.as_ref() {
        use std::fmt::Write;
        let _ = write!(&mut out, "{b:02x}");
    }
    out
}

fn base64url(bytes: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    let mut out = String::with_capacity(bytes.len().div_ceil(3) * 4);
    for chunk in bytes.chunks(3) {
        let b0 = chunk[0] as u32;
        let b1 = *chunk.get(1).unwrap_or(&0) as u32;
        let b2 = *chunk.get(2).unwrap_or(&0) as u32;
        let n = (b0 << 16) | (b1 << 8) | b2;
        out.push(TABLE[((n >> 18) & 63) as usize] as char);
        out.push(TABLE[((n >> 12) & 63) as usize] as char);
        if chunk.len() > 1 {
            out.push(TABLE[((n >> 6) & 63) as usize] as char);
        }
        if chunk.len() > 2 {
            out.push(TABLE[(n & 63) as usize] as char);
        }
    }
    out
}

fn new_token() -> String {
    let mut bytes = [0u8; 32];
    std::fs::File::open("/dev/urandom")
        .and_then(|mut f| f.read_exact(&mut bytes))
        .expect("random bytes");
    base64url(&bytes)
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Device {
    pub name: String,
    pub ip: String,
    pub approved_at: u64,
}

pub struct DeviceRegistry {
    path: PathBuf,
}

impl DeviceRegistry {
    pub fn new(path: PathBuf) -> Self {
        Self { path }
    }

    pub fn add(&self, name: &str, ip: &str) -> std::io::Result<String> {
        let token = new_token();
        let mut devices = self.load();
        let approved_at = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_secs())
            .unwrap_or(0);
        devices.insert(
            sha256_hex(&token),
            Device {
                name: name.into(),
                ip: ip.into(),
                approved_at,
            },
        );
        if let Some(parent) = self.path.parent() {
            std::fs::create_dir_all(parent)?;
        }
        std::fs::write(
            &self.path,
            serde_json::to_string_pretty(&devices).expect("devices as JSON"),
        )?;
        std::fs::set_permissions(&self.path, std::fs::Permissions::from_mode(0o600))?;
        Ok(token)
    }

    pub fn is_valid(&self, token: Option<&str>) -> bool {
        token.is_some_and(|t| !t.is_empty() && self.load().contains_key(&sha256_hex(t)))
    }

    fn load(&self) -> BTreeMap<String, Device> {
        std::fs::read_to_string(&self.path)
            .ok()
            .and_then(|text| serde_json::from_str(&text).ok())
            .unwrap_or_default()
    }
}

/// Prompts the desktop user with a `notify-send` notification offering Allow / Deny buttons.
/// Killing the future (e.g. client disconnect) kills `notify-send` and closes the prompt.
pub fn notify_send_prompt(timeout: Duration) -> Ask {
    Box::new(move |ip, name| {
        Box::pin(async move {
            let child = Command::new("notify-send")
                .args([
                    "--app-name=pc-remote",
                    &format!("--expire-time={}", timeout.as_millis()),
                    "--action=allow=Allow",
                    "--action=deny=Deny",
                    "pc-remote",
                    &format!("{name} ({ip}) wants to connect"),
                ])
                .kill_on_drop(true)
                .output();
            match tokio::time::timeout(timeout, child).await {
                Ok(Ok(out)) if out.status.success() => {
                    String::from_utf8_lossy(&out.stdout).trim() == "allow"
                }
                _ => false,
            }
        })
    })
}

#[derive(Debug, PartialEq)]
pub enum Refused {
    Busy,
    Denied,
}

struct WaitingGuard(Arc<Mutex<bool>>);
impl Drop for WaitingGuard {
    fn drop(&mut self) {
        *self.0.lock().unwrap() = false;
    }
}

pub struct Pairing {
    registry: DeviceRegistry,
    ask: Ask,
    deny_cooldown: Duration,
    waiting: Arc<Mutex<bool>>,
    denied: Mutex<HashMap<String, Instant>>,
}

impl Pairing {
    pub fn new(registry: DeviceRegistry, ask: Ask, deny_cooldown: Duration) -> Self {
        Self {
            registry,
            ask,
            deny_cooldown,
            waiting: Arc::new(Mutex::new(false)),
            denied: Mutex::new(HashMap::new()),
        }
    }

    pub fn is_valid(&self, token: Option<&str>) -> bool {
        self.registry.is_valid(token)
    }

    pub async fn request(&self, ip: &str, name: &str) -> Result<String, Refused> {
        if let Some(until) = self.denied.lock().unwrap().get(ip).copied()
            && Instant::now() < until
        {
            return Err(Refused::Denied);
        }
        {
            let mut waiting = self.waiting.lock().unwrap();
            if *waiting {
                return Err(Refused::Busy);
            }
            *waiting = true;
        }
        let _guard = WaitingGuard(self.waiting.clone());
        let device_name = if name.is_empty() { "Unknown device" } else { name };
        let allowed = (self.ask)(ip.to_string(), device_name.to_string()).await;
        if allowed {
            self.registry.add(device_name, ip).map_err(|_| Refused::Denied)
        } else {
            self.denied
                .lock()
                .unwrap()
                .insert(ip.to_string(), Instant::now() + self.deny_cooldown);
            Err(Refused::Denied)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn registry_approves_and_validates_tokens() {
        let dir = std::env::temp_dir().join(format!("pc-remote-auth-{}", std::process::id()));
        let path = dir.join("devices.json");
        let reg = DeviceRegistry::new(path);
        let token = reg.add("Phone", "192.168.1.5").unwrap();
        assert!(reg.is_valid(Some(&token)));
        assert!(!reg.is_valid(Some("wrong")));
        assert!(!reg.is_valid(None));
        let _ = std::fs::remove_dir_all(dir);
    }

    #[test]
    fn bearer_token_is_case_insensitive() {
        assert_eq!(bearer_token(Some("Bearer abc123")), Some("abc123"));
        assert_eq!(bearer_token(Some("bearer  xyz ")), Some("xyz"));
        assert_eq!(bearer_token(Some("Basic foo")), None);
    }

    #[tokio::test]
    async fn pairing_approves_and_cools_down_denied_ips() {
        let dir = std::env::temp_dir().join(format!("pc-remote-pair-{}", std::process::id()));
        let reg = DeviceRegistry::new(dir.join("devices.json"));
        let pairing = Pairing::new(
            reg,
            Box::new(|_ip, name| Box::pin(async move { name == "Phone" })),
            Duration::from_secs(60),
        );

        let token = pairing.request("192.168.1.2", "Phone").await.unwrap();
        assert!(pairing.is_valid(Some(&token)));

        assert_eq!(pairing.request("192.168.1.9", "Stranger").await, Err(Refused::Denied));
        // Cooldown refuses immediately even with an allowed name from the same IP.
        assert_eq!(pairing.request("192.168.1.9", "Phone").await, Err(Refused::Denied));
        let _ = std::fs::remove_dir_all(dir);
    }
}
