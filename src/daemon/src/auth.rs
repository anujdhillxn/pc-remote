//! Pairing gives a device's SSH key a list of loopback ports. OpenSSH enforces it.
use base64::{Engine, engine::general_purpose::STANDARD};
use ring::digest::{SHA256, digest};
use serde::Deserialize;
use std::{
    collections::HashMap,
    time::{Duration, Instant},
};
use tokio::{process::Command, sync::Mutex};

const HELPER: &str = "/usr/local/libexec/pc-remote-grant";

// ssh-rsa, exponent 65537, positive 2048-bit modulus with its leading zero.
const RSA_PREFIX: &[u8] = b"\0\0\0\x07ssh-rsa\0\0\0\x03\x01\0\x01\0\0\x01\x01\0";

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Enrollment {
    pub name: String,
    pub ports: Vec<u16>,
    pub key: String,
    pub nonce: String,
}

impl Enrollment {
    pub fn valid(&self) -> bool {
        (1..=16).contains(&self.ports.len())
            && self.ports[0] >= 1024
            && self.ports.is_sorted_by(|a, b| a < b)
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

    fn ports(&self, separator: &str) -> String {
        let ports: Vec<_> = self.ports.iter().map(u16::to_string).collect();
        ports.join(separator)
    }

    fn code(&self) -> String {
        let message = format!(
            "pc-remote-v2:{}:{}:{}",
            self.ports(","),
            self.key,
            self.nonce
        );
        let hash = digest(&SHA256, message.as_bytes());
        let number = u32::from_be_bytes(hash.as_ref()[..4].try_into().unwrap());
        format!("{:06}", number % 1_000_000)
    }

    async fn approve(&self, ip: &str) -> bool {
        let message = format!(
            "{} ({ip}) wants to use these ports on this computer: {}\n\nCode: {}\n\nIt gets full access to them, in place of any it had. Check the code on the device before allowing.",
            self.name,
            self.ports(", "),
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
            &self.ports(","),
            &self.key,
            self.name.trim(),
        ]);
        success(grant, 60).await
    }
}

async fn success(mut command: Command, seconds: u64) -> bool {
    matches!(tokio::time::timeout(Duration::from_secs(seconds),
        command.kill_on_drop(true).status()).await, Ok(Ok(s)) if s.success())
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
    pub async fn request(&self, ip: &str, body: &Enrollment) -> Result<(), Refused> {
        let mut denied = self.cooldown.try_lock().map_err(|_| Refused::Busy)?;
        denied.retain(|_, until| *until > Instant::now());
        if denied.contains_key(ip) || !body.valid() {
            return Err(Refused::Denied);
        }
        denied.insert(ip.to_owned(), Instant::now() + Duration::from_secs(300));
        if body.approve(ip).await {
            denied.remove(ip);
            Ok(())
        } else {
            Err(Refused::Denied)
        }
    }
}

#[cfg(test)]
pub mod tests {
    use super::*;

    /// A well-formed public key.
    pub fn key() -> String {
        let mut key = vec![0u8; 279];
        key[..RSA_PREFIX.len()].copy_from_slice(RSA_PREFIX);
        key[RSA_PREFIX.len()] = 128;
        key[278] = 1;
        STANDARD.encode(key)
    }

    #[test]
    fn enrollment_validates_inputs_and_binds_code() {
        let mut e = Enrollment {
            name: "Phone".into(),
            ports: vec![5000, 12345],
            key: "public".into(),
            nonce: "1".repeat(32),
        };
        assert_eq!(e.code(), "389226");
        assert!(!e.valid());
        e.key = key();
        assert!(e.valid());
        let code = e.code();
        e.ports = vec![5000, 12346];
        assert!(e.valid());
        assert_ne!(e.code(), code);
        e.name = "Fake\nAllow".into();
        assert!(!e.valid());
        e.name = "Watch".into();
        for ports in [
            vec![],
            vec![1023],
            vec![5000, 5000],
            vec![5001, 5000],
            (5000..5017).collect(),
        ] {
            e.ports = ports;
            assert!(!e.valid());
        }
    }
}
