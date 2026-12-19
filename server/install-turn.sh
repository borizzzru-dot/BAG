#!/usr/bin/env bash
# Установка TURN-сервера (coturn) на тот же VPS и подключение его к сигнальному серверу BAG.
# Запуск от root:  bash install-turn.sh bag.al29bag.site
# TURN нужен, когда прямое соединение телефонов невозможно (мобильная сеть, строгий NAT).
set -euo pipefail
DOMAIN="${1:?Укажите домен: bash install-turn.sh bag.al29bag.site}"
[ "$(id -u)" = 0 ] || { echo "Запустите от root"; exit 1; }

apt-get update -y
DEBIAN_FRONTEND=noninteractive apt-get install -y coturn openssl

SECRET="$(openssl rand -hex 24)"
cat > /etc/turnserver.conf <<CONF
listening-port=3478
fingerprint
use-auth-secret
static-auth-secret=${SECRET}
realm=${DOMAIN}
total-quota=20
no-multicast-peers
no-cli
no-tls
no-dtls
min-port=49160
max-port=49200
denied-peer-ip=10.0.0.0-10.255.255.255
denied-peer-ip=172.16.0.0-172.31.255.255
denied-peer-ip=192.168.0.0-192.168.255.255
denied-peer-ip=127.0.0.0-127.255.255.255
CONF
sed -i 's/^#\?TURNSERVER_ENABLED=.*/TURNSERVER_ENABLED=1/' /etc/default/coturn 2>/dev/null || true
systemctl enable coturn
systemctl restart coturn

if command -v ufw >/dev/null && ufw status | grep -q active; then
  ufw allow 3478/tcp; ufw allow 3478/udp; ufw allow 49160:49200/udp
fi

mkdir -p /etc/systemd/system/bag.service.d
cat > /etc/systemd/system/bag.service.d/turn.conf <<CONF
[Service]
Environment="TURN_SECRET=${SECRET}"
Environment="TURN_URLS=turn:${DOMAIN}:3478?transport=udp,turn:${DOMAIN}:3478?transport=tcp"
CONF
chmod 600 /etc/systemd/system/bag.service.d/turn.conf
systemctl daemon-reload
systemctl restart bag

echo
echo "Готово. coturn: $(systemctl is-active coturn), bag: $(systemctl is-active bag)"
echo "Если у VPS есть внешний firewall в панели хостинга, откройте порты 3478 (TCP/UDP) и 49160-49200 (UDP)."
