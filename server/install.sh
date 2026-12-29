#!/usr/bin/env bash
# Установка сервера BAG на Ubuntu/Debian VPS (от root). Другие сервисы (в т.ч. VAV) не затрагивает:
# BAG слушает только 127.0.0.1:8081 под отдельным systemd-сервисом "bag".
set -euo pipefail
PORT="${PORT:-8081}"
DIR=/opt/bag

if ! command -v git >/dev/null; then apt-get update -y && apt-get install -y git curl; fi
# Use a verified side-by-side runtime; never replace the system Node used
# by other services. Provision official Node >=22.13 separately if needed.
NODE_BIN="${BAG_NODE_BIN:-$(command -v node || true)}"
if [ -z "$NODE_BIN" ] || [ ! -x "$NODE_BIN" ]; then echo "Set BAG_NODE_BIN to verified Node >=22.13" >&2; exit 1; fi
NODE_BIN="$(readlink -f "$NODE_BIN")"
if ! "$NODE_BIN" -e 'const [a,b]=process.versions.node.split(".").map(Number);if(a<22||(a===22&&b<13))process.exit(1);require("node:sqlite")'; then
  echo "BAG requires Node >=22.13 with node:sqlite; existing system Node was not changed." >&2; exit 1
fi
NODE_DIR="$(dirname "$NODE_BIN")"
test -x "$NODE_DIR/npm" || { echo "Verified runtime must include npm" >&2; exit 1; }

if [ -d "$DIR/.git" ]; then git -C "$DIR" pull --ff-only; else git clone https://github.com/borizzzru-dot/BAG "$DIR"; fi
(cd "$DIR/server" && PATH="$NODE_DIR:$PATH" "$NODE_DIR/npm" ci --omit=dev)
mkdir -p /var/lib/bag

cat > /etc/systemd/system/bag.service <<UNIT
[Unit]
Description=BAG signaling server
After=network.target

[Service]
WorkingDirectory=$DIR/server
Environment=PORT=$PORT HOST=127.0.0.1 USERS_FILE=/var/lib/bag/users.json
ExecStart=$NODE_BIN server.js
Restart=always
User=nobody
Group=nogroup
StateDirectory=bag

[Install]
WantedBy=multi-user.target
UNIT
chown nobody:nogroup /var/lib/bag
systemctl daemon-reload
systemctl enable --now bag
sleep 1
systemctl --no-pager status bag | head -8
echo "--- health:"; curl -s "http://127.0.0.1:$PORT/health"; echo
