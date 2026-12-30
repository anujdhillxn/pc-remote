//! Enrollment is pinned HTTPS. The root-owned OpenSSH file is also the source of
//! truth for proxy grants. Forwarded connections are NOT trusted just for being local.
use base64::{
    Engine,
    engine::general_purpose::{STANDARD, URL_SAFE_NO_PAD},
};
use ring::{
    digest::{SHA256, digest},
    rand::{SecureRandom, SystemRandom},
};
use serde::Deserialize;
use std::{
    collections::HashMap,
    time::{Duration, Instant},
};
use tokio::{process::Command, sync::Mutex};

const KEYS: &str = "/etc/pc-remote/authorized_keys";
const HELPER: &str = "/usr/local/libexec/pc-remote-grant";

// ssh-rsa, exponent 65537, positive 2048-bit modulus with its leading zero.
const RSA_PREFIX: &[u8] = b"\0\0\0\x07ssh-rsa\0\0\0\x03\x01\0\x01\0\0\x01\x01\0";

#[derive(Deserialize)]
pub struct Enrollment {
    pub name: String,
    pub scope: String,
    pub key: String,
    pub nonce: String,
}

fn access(scope: &str) -> Option<&'static str> {
    match scope {
        "igbot" => Some("igbot API (including account actions)"),
        "saambha" => Some("Saambha (desktop commands)"),
        "air-mouse" => Some("Air Mouse (pointer and buttons)"),
        _ => None,
    }
}

impl Enrollment {
    pub fn valid(&self) -> bool {
        access(&self.scope).is_some()
            && self.key.len() == 372
            && STANDARD.decode(&self.key).is_ok_and(|b| {
                b.len() == 279
                    && b.starts_with(RSA_PREFIX)
                    && b[RSA_PREFIX.len()] >= 128
                    && b[278] & 1 == 1
            })
            && self.nonce.len() == 32
            && self.nonce.bytes().all(|b| b.is_ascii_hexdigit())
            && !self.name.trim().is_empty()
            && self.name.len() <= 80
            && self
                .name
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b" _-().".contains(&b))
    }

    fn code(&self) -> String {
        let message = format!("pc-remote-v1:{}:{}:{}", self.scope, self.key, self.nonce);
        let hash = digest(&SHA256, message.as_bytes());
        let number = u32::from_be_bytes(hash.as_ref()[..4].try_into().unwrap());
        format!("{:06}", number % 1_000_000)
    }

    async fn approve(&self, ip: &str, token_hash: &str) -> bool {
        let Some(access) = access(&self.scope) else {
            return false;
        };
        let message = format!(
            "{} ({ip}) requests:\n{access}\n\nCode: {}\n\nOnly allow if the code matches your device. Administrator authentication follows.",
            self.name,
            self.code()
        );
        let mut prompt = Command::new("/usr/bin/zenity");
        prompt.args([
            "--question",
            "--no-markup",
            "--default-cancel",
            "--title=PC Remote pairing",
            "--ok-label=Allow",
            "--cancel-label=Deny",
            "--timeout=60",
            "--text",
            &message,
        ]);
        if !success(prompt, 62).await {
            return false;
        }
        let mut grant = Command::new("/usr/bin/pkexec");
        grant.args([
            "--disable-internal-agent",
            HELPER,
            &self.scope,
            &self.key,
            token_hash,
        ]);
        success(grant, 60).await
    }
}

async fn success(mut command: Command, seconds: u64) -> bool {
    matches!(tokio::time::timeout(Duration::from_secs(seconds),
        command.kill_on_drop(true).status()).await, Ok(Ok(s)) if s.success())
}

fn hash(token: &str) -> String {
    URL_SAFE_NO_PAD.encode(digest(&SHA256, token.as_bytes()).as_ref())
}

fn permits(keys: &str, token: &str, path: &str) -> bool {
    if token.len() != 43 {
        return false;
    }
    let expected = hash(token);
    keys.lines()
        .filter(|line| line.starts_with("restrict,"))
        .any(|line| {
            let Some(("pc-remote", rest)) = line
                .split_ascii_whitespace()
                .last()
                .and_then(|v| v.split_once(':'))
            else {
                return false;
            };
            let Some((scope, actual)) = rest.split_once(':') else {
                return false;
            };
            if actual != expected {
                return false;
            }
            access(scope).is_some()
                && (path == "/status"
                    || path
                        .strip_prefix("/proxy/")
                        .and_then(|p| p.split('/').next())
                        == Some(scope))
        })
}

pub async fn authorized(header: Option<&str>, path: &str) -> bool {
    let Some((scheme, token)) = header.and_then(|h| h.split_once(' ')) else {
        return false;
    };
    if !scheme.eq_ignore_ascii_case("Bearer") {
        return false;
    }
    tokio::fs::read_to_string(KEYS)
        .await
        .is_ok_and(|keys| permits(&keys, token, path))
}

#[derive(Debug, PartialEq)]
pub enum Refused {
    Busy,
    Denied,
}

#[derive(Default)]
pub struct Pairing {
    cooldown: Mutex<HashMap<String, Instant>>,
}

impl Pairing {
    pub async fn request(&self, ip: &str, body: &Enrollment) -> Result<String, Refused> {
        let mut denied = self.cooldown.try_lock().map_err(|_| Refused::Busy)?;
        denied.retain(|_, until| *until > Instant::now());
        if denied.contains_key(ip) || !body.valid() {
            return Err(Refused::Denied);
        }
        let mut bytes = [0; 32];
        SystemRandom::new()
            .fill(&mut bytes)
            .map_err(|_| Refused::Denied)?;
        let token = URL_SAFE_NO_PAD.encode(bytes);
        denied.insert(ip.to_owned(), Instant::now() + Duration::from_secs(300));
        if body.approve(ip, &hash(&token)).await {
            denied.remove(ip);
            Ok(token)
        } else {
            Err(Refused::Denied)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn scoped_routes_require_current_grants() {
        let token = "A".repeat(43);
        let record = |scope| {
            format!(
                "restrict,port-forwarding ssh-rsa ... pc-remote:{scope}:{}",
                hash(&token)
            )
        };
        let igbot = record("igbot");
        for (scope, path) in [
            ("igbot", "/proxy/igbot/accounts"),
            ("air-mouse", "/proxy/air-mouse/mouse"),
            ("saambha", "/proxy/saambha/commands"),
        ] {
            let grant = record(scope);
            assert!(permits(&grant, &token, "/status"));
            assert!(permits(&grant, &token, path));
            assert!(!permits(&grant, &token, "/mouse"));
            assert!(!permits(&grant, &token, &format!("/proxy/{scope}x")));
            for other in ["control", "igbot", "air-mouse", "saambha"] {
                assert_eq!(permits(&record(other), &token, path), scope == other);
            }
        }
        assert!(permits(&igbot, &token, "/proxy/igbot/monitor/demo"));
        assert!(!permits(&record("control"), &token, "/status"));
        for keys in ["", &record("other"), &format!("# {igbot}")] {
            assert!(!permits(keys, &token, "/status"));
        }
        assert!(!permits(&igbot, &"B".repeat(43), "/status"));
        assert!(!permits(&igbot, "", "/status"));
    }

    #[test]
    fn enrollment_validates_inputs_and_binds_code() {
        let mut e = Enrollment {
            name: "Phone".into(),
            scope: "igbot".into(),
            key: "public".into(),
            nonce: "1".repeat(32),
        };
        assert_eq!(e.code(), "750821");
        assert!(!e.valid());
        let mut key = vec![0u8; 279];
        key[..RSA_PREFIX.len()].copy_from_slice(RSA_PREFIX);
        key[RSA_PREFIX.len()] = 128;
        key[278] = 1;
        e.key = STANDARD.encode(key);
        assert!(e.valid());
        let code = e.code();
        e.scope = "air-mouse".into();
        assert!(e.valid());
        assert_ne!(e.code(), code);
        e.name = "Fake\nAllow".into();
        assert!(!e.valid());
        e.name = "Watch".into();
        e.scope = "all".into();
        assert!(!e.valid());
    }
}
