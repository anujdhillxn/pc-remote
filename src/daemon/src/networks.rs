//! The networks new devices may pair on: NetworkManager's connections, one `<uuid> <name>` a line.
//! A connection holds its password, so a network that only copies the name isn't it.
use std::{io, net::IpAddr, path::Path};
use tokio::process::Command;

async fn nmcli(args: &[&str]) -> io::Result<String> {
    let out = Command::new("nmcli").args(args).output().await?;
    if !out.status.success() {
        return Err(io::Error::other(
            String::from_utf8_lossy(&out.stderr).trim().to_owned(),
        ));
    }
    Ok(String::from_utf8_lossy(&out.stdout).into_owned())
}

/// The connection that has [address], in `nmcli device show`'s blocks of one device each.
fn connection(devices: &str, address: IpAddr) -> Option<&str> {
    let address = format!("{address}/");
    devices.split("\n\n").find_map(|device| {
        let mut uuid = None;
        let mut here = false;
        for (field, value) in device.lines().filter_map(|line| line.split_once(':')) {
            match field {
                "GENERAL.CON-UUID" => uuid = Some(value).filter(|v| !v.is_empty()),
                _ => here |= value.starts_with(&address),
            }
        }
        uuid.filter(|_| here)
    })
}

fn listed(list: &str, uuid: &str) -> bool {
    list.lines()
        .any(|line| line.split_whitespace().next() == Some(uuid))
}

/// Whether the network where this computer is [address] is in [file]. Any failure means no.
pub async fn allows(file: &Path, address: IpAddr) -> bool {
    let Ok(list) = tokio::fs::read_to_string(file).await else {
        return false;
    };
    match nmcli(&["-t", "-f", "GENERAL.CON-UUID,IP4.ADDRESS", "device", "show"]).await {
        Ok(devices) => connection(&devices, address).is_some_and(|uuid| listed(&list, uuid)),
        Err(e) => {
            eprintln!("Can't tell which network this is: {e}");
            false
        }
    }
}

/// Adds the saved network called [name] to [file].
pub async fn allow(file: &Path, name: &str) -> io::Result<()> {
    let found = nmcli(&["-g", "connection.uuid", "connection", "show", "id", name]).await?;
    let mut list = match tokio::fs::read_to_string(file).await {
        Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e),
        list => list.unwrap_or_default(),
    };
    for uuid in found.split_whitespace() {
        if !listed(&list, uuid) {
            list += &format!("{uuid} {name}\n");
        }
    }
    tokio::fs::write(file, list).await
}

#[cfg(test)]
mod tests {
    use super::*;

    const DEVICES: &str = "GENERAL.CON-UUID:home-uuid\nIP4.ADDRESS[1]:192.168.0.14/24\n\n\
        GENERAL.CON-UUID:cable-uuid\nIP4.ADDRESS[1]:10.0.0.2/8\nIP4.ADDRESS[2]:192.168.0.1/24\n\n\
        GENERAL.CON-UUID:\nIP4.ADDRESS[1]:172.17.0.1/16\n";

    #[test]
    fn a_network_is_the_connection_with_the_address() {
        let on = |address: &str| connection(DEVICES, address.parse().unwrap());
        assert_eq!(on("192.168.0.14"), Some("home-uuid"));
        assert_eq!(on("192.168.0.1"), Some("cable-uuid"));
        assert_eq!(on("172.17.0.1"), None);
        assert_eq!(on("192.168.0.2"), None);
    }

    #[test]
    fn only_a_listed_uuid_counts_not_a_name() {
        let list = "home-uuid Home\n";
        assert!(listed(list, "home-uuid"));
        assert!(!listed(list, "Home"));
        assert!(!listed(list, "home"));
        assert!(!listed("", ""));
    }

    #[tokio::test]
    async fn no_list_allows_nothing() {
        assert!(!allows(Path::new("/nonexistent"), "127.0.0.1".parse().unwrap()).await);
    }
}
