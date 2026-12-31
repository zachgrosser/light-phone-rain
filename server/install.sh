#!/bin/bash
# Installs or updates the radar server on a Raspberry Pi. Run it on the Pi: sudo ./install.sh
set -euo pipefail

[ "$(id -u)" = 0 ] || { echo "Run this with sudo." >&2; exit 1; }
cd "$(dirname "$0")"

APP=/opt/drizzle-radar
KEY_FILE=/etc/drizzle-radar.env

if ! python3 -c 'import ensurepip, venv' 2>/dev/null; then
  apt-get update
  apt-get install -y python3-venv
fi

# deploy.sh puts the key here
if [ -s knmi.env ]; then
  install -m 600 -o root -g root knmi.env "$KEY_FILE"
  rm -f knmi.env
fi

if [ ! -s "$KEY_FILE" ]; then
  read -rsp "Paste the KNMI key (it won't show), then press Return: " key
  echo
  [ -n "$key" ] || { echo "No key entered." >&2; exit 1; }
  (umask 077; printf 'KNMI_API_KEY=%s\n' "$key" > "$KEY_FILE")
fi

mkdir -p "$APP"
[ -x "$APP/venv/bin/python" ] || python3 -m venv "$APP/venv"
# Ready-made packages only: building these on a Pi takes very long.
"$APP/venv/bin/pip" install --quiet --only-binary=:all: -r requirements.txt
install -m 644 server.py source.py agent.py radar.py knmi.py dwd.py eccc.py alerts.py storm.py "$APP/"
install -m 644 drizzle-radar.service /etc/systemd/system/

systemctl daemon-reload
systemctl enable --quiet drizzle-radar
systemctl restart drizzle-radar

echo "Waiting for the first radar file..."
for _ in $(seq 30); do
  if curl -fsS http://127.0.0.1:8377/health 2>/dev/null; then
    echo
    echo "The radar server is running."
    exit 0
  fi
  sleep 2
done
echo "No radar yet. See what's wrong with: journalctl -u drizzle-radar -n 20" >&2
exit 1
