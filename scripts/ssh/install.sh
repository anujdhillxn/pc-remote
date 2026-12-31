#!/bin/bash
# Fresh Pop!_OS/Ubuntu install only. Never replace an existing SSH configuration.
set -euo pipefail
cd "$(dirname "$0")"
wifi=${1:?Usage: ./install.sh Wi-Fi-interface}
[[ $EUID != 0 && $wifi =~ ^[a-zA-Z0-9_-]+$ && -d /sys/class/net/$wifi/wireless ]] ||
    { echo 'Run as your desktop user with the Wi-Fi interface name.' >&2; exit 1; }
systemctl is-active --quiet polkit
systemctl is-active --quiet avahi-daemon
for tool in zenity pkexec ssh-keygen; do command -v "$tool" >/dev/null; done
if [[ -e /usr/sbin/sshd || -e /etc/pc-remote || -e /etc/avahi/services/pc-remote.service ||
      -e /usr/local/libexec/pc-remote-grant || -e /etc/systemd/system/pc-remote-ssh.socket ]] ||
   id pc-remote >/dev/null 2>&1 || systemctl is-active --quiet ssh.service ssh.socket; then
    echo 'Existing SSH or PC Remote setup. Review the configuration manually.' >&2
    exit 1
fi
[[ -z $(ss -Hltn 'sport = :2222 or sport = :8770') ]] || { echo 'Port 2222 or 8770 is busy.' >&2; exit 1; }
echo 'Installing a separate Wi-Fi-only SSH endpoint. The distro login SSH units will be masked.'
sudo systemctl mask ssh.socket ssh.service
sudo apt-get install --no-install-recommends openssh-server
sudo useradd --system --no-create-home --home-dir /nonexistent --shell /usr/sbin/nologin pc-remote
sudo install -d -m 755 /etc/pc-remote /run/sshd /usr/local/libexec
sudo ssh-keygen -q -t ecdsa -b 256 -N '' -f /etc/pc-remote/host_key
sudo install -m 644 /dev/null /etc/pc-remote/authorized_keys
sudo install -m 644 sshd_config /etc/pc-remote/
sudo /usr/sbin/sshd -t -f /etc/pc-remote/sshd_config
sudo install -m 644 com.pcremote.pair-device.policy /usr/share/polkit-1/actions/
sudo install -m 755 pc-remote-grant /usr/local/libexec/
sudo install -m 644 pc-remote-ssh@.service /etc/systemd/system/
sed "s/@WIFI@/$wifi/" pc-remote-ssh.socket | sudo tee /etc/systemd/system/pc-remote-ssh.socket >/dev/null
sudo systemctl daemon-reload
sudo systemctl enable --now pc-remote-ssh.socket
sudo install -m 644 pc-remote.service /etc/avahi/services/
