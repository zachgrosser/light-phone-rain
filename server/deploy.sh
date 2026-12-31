#!/bin/bash
# Copies the radar server from this computer to the Pi and installs or updates it there.
#   ./deploy.sh [user@pi]
#   ./deploy.sh --tunnel rain.example.com [user@pi]   sets up its public address
set -euo pipefail

TUNNEL=""
if [ "${1:-}" = "--tunnel" ]; then
  TUNNEL="${2:?Add the address, like rain.example.com}"
  shift 2
fi
PI="${1:-pi@pi.hole}"
KEY_DIR="$HOME/.config/drizzle"
cd "$(dirname "$0")"

# One connection for every step, so the password is only asked for once.
SOCKET_DIR="$(mktemp -d /tmp/drizzle.XXXXXX)"
SSH=(ssh -o ControlMaster=auto -o "ControlPath=$SOCKET_DIR/ssh" -o ControlPersist=120)
trap '"${SSH[@]}" -O exit "$PI" 2>/dev/null || true; rm -rf "$SOCKET_DIR"' EXIT

FILES=(server.py source.py agent.py radar.py knmi.py dwd.py eccc.py alerts.py storm.py requirements.txt drizzle-radar.service install.sh drizzle-tunnel.service tunnel.sh)

echo "Connecting to $PI (type the Pi's password if it asks)..."
"${SSH[@]}" "$PI" 'mkdir -p ~/drizzle-radar && chmod 700 ~/drizzle-radar'

echo "Copying the server..."
COPYFILE_DISABLE=1 tar -cf - "${FILES[@]}" | "${SSH[@]}" "$PI" 'tar -xf - -C ~/drizzle-radar'
if [ -n "$TUNNEL" ]; then
  "${SSH[@]}" -t "$PI" "cd ~/drizzle-radar && sudo ./tunnel.sh $(printf %q "$TUNNEL")"
  exit
fi
if [ -s "$KEY_DIR/knmi.env" ]; then
  "${SSH[@]}" "$PI" 'umask 077; cat > ~/drizzle-radar/knmi.env' < "$KEY_DIR/knmi.env"
fi

echo "Installing (it may ask for the same password again)..."
"${SSH[@]}" -t "$PI" 'cd ~/drizzle-radar && sudo ./install.sh'
