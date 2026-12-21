//! Device pairing and bearer-token authentication.
//!
//! Approved devices live in `devices.json` (keyed by SHA-256 of their token; the token itself is never stored).
//! Requests from localhost (127.0.0.1 / ::1) are always allowed.

use std::collections::{BTreeMap, HashMap};
use std::io::Read;
use std::net::IpAddr;
use std::os::unix::fs::PermissionsExt;
use std::path::PathBuf;
use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};

use ring::digest::{SHA256, digest};
use serde::{Deserialize, Serialize};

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

#[derive(Clone, Debug, Serialize)]
#[serde(tag = "status", rename_all = "lowercase")]
pub enum PairStatus {
    Pending,
    Approved { token: String },
    Denied,
}

pub struct Pairing {
    registry: DeviceRegistry,
    requests: Mutex<HashMap<String, PairStatus>>,
}

impl Pairing {
    pub fn new(registry: DeviceRegistry) -> Self {
        Self {
            registry,
            requests: Mutex::new(HashMap::new()),
        }
    }

    pub fn is_valid(&self, token: Option<&str>) -> bool {
        self.registry.is_valid(token)
    }

    pub fn start(&self, name: String, ip: String) -> String {
        let id = new_token();
        self.requests
            .lock()
            .unwrap()
            .insert(id.clone(), PairStatus::Pending);
        let _ = (name, ip);
        id
    }

    pub fn approve(&self, id: &str, name: &str, ip: &str) -> std::io::Result<Option<String>> {
        let mut reqs = self.requests.lock().unwrap();
        if !matches!(reqs.get(id), Some(PairStatus::Pending)) {
            return Ok(None);
        }
        let token = self.registry.add(name, ip)?;
        reqs.insert(id.to_string(), PairStatus::Approved { token: token.clone() });
        Ok(Some(token))
    }

    pub fn deny(&self, id: &str) {
        let mut reqs = self.requests.lock().unwrap();
        if matches!(reqs.get(id), Some(PairStatus::Pending)) {
            reqs.insert(id.to_string(), PairStatus::Denied);
        }
    }

    pub fn status(&self, id: &str) -> Option<PairStatus> {
        self.requests.lock().unwrap().get(id).cloned()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn registry_approves_and_validates_tokens() {
        let dir = std::env::temp_dir().join(format!("pc-remote-auth-{}", std::process::id()));
        let path = dir.join("devices.json");
        let reg = DeviceRegistry::new(path.clone());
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
}
