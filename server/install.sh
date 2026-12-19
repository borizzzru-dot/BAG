#!/usr/bin/env bash
# Установка сервера BAG на Ubuntu/Debian VPS (от root). Другие сервисы (в т.ч. VAV) не затрагивает:
# BAG слушает только 127.0.0.1:8081 под отдельным systemd-сервисом "bag".
set -euo pipefail
PORT="${PORT:-8081}"
DIR=/opt/bag

if ! command -v git >/dev/null; then apt-get update -y && apt-get install -y git curl; fi
NODE_MAJOR=0
command -v node >/dev/null && NODE_MAJOR=$(node -p 'process.versions.node.split(".")[0]')
if [ "$NODE_MAJOR" -lt 18 ]; then
  curl -fsSL https://deb.nodesource.com/setup_22.x | bash -
  apt-get install -y nodejs
fi

if [ -d "$DIR/.git" ]; then git -C "$DIR" pull --ff-only; else git clone https://github.com/borizzzru-dot/BAG "$DIR"; fi
(cd "$DIR/server" && npm install --omit=dev)
mkdir -p /var/lib/bag

cat > /etc/systemd/system/bag.service <<UNIT
[Unit]
Description=BAG signaling server
After=network.target

[Service]
WorkingDirectory=$DIR/server
Environment=PORT=$PORT HOST=127.0.0.1 USERS_FILE=/var/lib/bag/users.json
ExecStart=$(command -v node) server.js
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
