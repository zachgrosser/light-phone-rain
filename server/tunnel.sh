#!/bin/bash
# Gives the radar server a public address through Cloudflare. Run it on the Pi:
#   sudo ./tunnel.sh rain.example.com
# The domain has to be on Cloudflare already.
set -euo pipefail

HOST="${1:-}"
[ -n "$HOST" ] || { echo "Usage: sudo ./tunnel.sh rain.example.com" >&2; exit 1; }
[ "$(id -u)" = 0 ] || { echo "Run this with sudo." >&2; exit 1; }
cd "$(dirname "$0")"

NAME=drizzle-radar
DIR=/etc/drizzle-tunnel

curl -fsS http://127.0.0.1:8377/health >/dev/null || { echo "The radar server isn't running. Run install.sh first." >&2; exit 1; }

# Some Pi-holes already use cloudflared for DNS, so an existing one is left as it is.
if ! command -v cloudflared >/dev/null; then
  echo "Installing cloudflared from Cloudflare..."
  curl -fsSL https://pkg.cloudflare.com/cloudflare-main.gpg -o /usr/share/keyrings/cloudflare-main.gpg
  echo "deb [signed-by=/usr/share/keyrings/cloudflare-main.gpg] https://pkg.cloudflare.com/cloudflared any main" \
    > /etc/apt/sources.list.d/cloudflared.list
  apt-get update -qq
  apt-get install -y -qq cloudflared
fi

mkdir -p "$DIR"
if [ ! -s "$DIR/tunnel.json" ]; then
  # The sign-in can change the whole domain, so it's only kept until the tunnel exists.
  HOME="$(mktemp -d)"
  export HOME
  trap 'rm -rf "$HOME"' EXIT
  echo
  echo "Open the link below in your browser, choose the domain and click Authorize."
  cloudflared tunnel login
  (umask 077; cloudflared tunnel create --credentials-file "$DIR/tunnel.json" "$NAME")
  cloudflared tunnel route dns "$NAME" "$HOST"
fi
chmod 600 "$DIR/tunnel.json"

# cloudflared writes whole addresses, with the location in them, in its error messages.
cat > "$DIR/config.yml" <<CONFIG
tunnel: $NAME
loglevel: fatal
transport-loglevel: fatal
ingress:
  - hostname: $HOST
    path: ^/(v1/nowcast|v1/warnings|health)$
    service: http://127.0.0.1:8377
  - service: http_status:404
CONFIG
TUNNEL_ID="$(sed -n 's/.*"TunnelID":"\([^"]*\)".*/\1/p' "$DIR/tunnel.json")"
[ -n "$TUNNEL_ID" ] || { echo "Couldn't read the tunnel's id." >&2; exit 1; }
sed -i "s/^tunnel: .*/tunnel: $TUNNEL_ID/" "$DIR/config.yml"
cloudflared --config "$DIR/config.yml" tunnel ingress validate

install -m 644 drizzle-tunnel.service /etc/systemd/system/
systemctl daemon-reload
systemctl enable --quiet drizzle-tunnel
systemctl restart drizzle-tunnel

echo "Waiting for https://$HOST ..."
for _ in $(seq 30); do
  if curl -fsS -m 5 "https://$HOST/health" 2>/dev/null; then
    echo
    echo "The tunnel is running."
    exit 0
  fi
  sleep 3
done
echo "The address doesn't answer yet. A new address can take a few minutes. If it stays like this: journalctl -u drizzle-tunnel -n 20" >&2
exit 1
