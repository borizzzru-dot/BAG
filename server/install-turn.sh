#!/usr/bin/env bash
# TURN-сервер (coturn) для BAG на ОДНОМ VPS вместе с VAV.
#
# Важно: coturn на сервере один и общий. Этот скрипт НИЧЕГО не затирает, а собирает
# единый /etc/turnserver.conf, в котором работают сразу оба приложения:
#   * VAV  — постоянный пользователь (user=…) и общий секрет из /opt/vav;
#   * BAG  — временные пароли по тому же секрету (use-auth-secret).
# Скрипт можно запускать сколько угодно раз: результат один и тот же. Прежний файл
# сохраняется рядом как turnserver.conf.bak-<время>.
#
# Запуск от root:  bash install-turn.sh bag.al29bag.site
set -euo pipefail

DOMAIN="${1:-}"
CONF="${TURN_CONF:-/etc/turnserver.conf}"
VAVDIR="${VAV_DIR:-/opt/vav}"
SYSD="${SYSTEMD_DIR:-/etc/systemd/system}"
DRY="${DRY_RUN:-}"

run() { if [ -n "$DRY" ]; then echo "[dry-run] $*"; else "$@"; fi; }
[ -n "$DRY" ] || [ "$(id -u)" = 0 ] || { echo "Запустите от root"; exit 1; }

DROPIN="$SYSD/bag.service.d/turn.conf"

# домен: из аргумента или из прежней установки
if [ -z "$DOMAIN" ] && [ -f "$DROPIN" ]; then
  DOMAIN="$(grep -o 'turn:[^:]*:3478' "$DROPIN" | head -1 | cut -d: -f2 || true)"
fi
[ -n "$DOMAIN" ] || { echo "Укажите домен: bash install-turn.sh bag.al29bag.site"; exit 1; }

if [ -z "$DRY" ]; then
  apt-get update -y
  DEBIAN_FRONTEND=noninteractive apt-get install -y coturn openssl curl iproute2
fi

# ---------- секрет: единый для VAV и BAG ----------
SECRET=""
# 1) то, что реально выдаёт сервер VAV (приложения VAV получают пароли именно по нему)
[ -f "$VAVDIR/server.js" ] && SECRET="$(grep -o "createHmac('sha1', '[0-9a-f]*'" "$VAVDIR/server.js" | head -1 | sed "s/.*, '//; s/'//" || true)"
# 2) запись установщика VAV
if [ -z "$SECRET" ] && [ -f "$VAVDIR/secrets" ]; then SECRET="$(grep '^SECRET=' "$VAVDIR/secrets" | head -1 | cut -d= -f2- || true)"; fi
# 3) уже настроенный coturn
if [ -z "$SECRET" ] && [ -f "$CONF" ]; then SECRET="$(grep '^static-auth-secret=' "$CONF" | head -1 | cut -d= -f2- || true)"; fi
# 4) прежний секрет BAG
if [ -z "$SECRET" ] && [ -f "$DROPIN" ]; then SECRET="$(grep -o 'TURN_SECRET=[^"]*' "$DROPIN" | head -1 | cut -d= -f2- || true)"; fi
# 5) новая установка без VAV
[ -n "$SECRET" ] || SECRET="$(openssl rand -hex 24)"

# ---------- постоянный пользователь VAV (его «строка подключения» остаётся рабочей) ----------
USERS=""
if [ -f "$VAVDIR/secrets" ]; then
  U="$(grep '^USER_=' "$VAVDIR/secrets" | head -1 | cut -d= -f2- || true)"
  P="$(grep '^PASS=' "$VAVDIR/secrets" | head -1 | cut -d= -f2- || true)"
  [ -n "$U" ] && [ -n "$P" ] && USERS="user=$U:$P"
fi
if [ -f "$CONF" ]; then   # пользователи, уже прописанные вручную
  while IFS= read -r l; do
    case "$USERS" in *"$l"*) ;; *) USERS="${USERS:+$USERS
}$l" ;; esac
  done < <(grep '^user=' "$CONF" || true)
fi

# ---------- адреса ----------
LOCAL_IP="${LOCAL_IP:-$(ip -4 route get 1.1.1.1 2>/dev/null | awk '{for(i=1;i<NF;i++) if($i=="src") print $(i+1)}' | head -1)}"
EXT_LINE=""
[ -f "$CONF" ] && EXT_LINE="$(grep '^external-ip=' "$CONF" | head -1 | cut -d= -f2- || true)"
if [ -z "$EXT_LINE" ]; then
  PUB="${PUBLIC_IP:-$(curl -4 -fsS --max-time 10 https://api.ipify.org 2>/dev/null || echo "$LOCAL_IP")}"
  EXT_LINE="$PUB"; [ "$PUB" != "$LOCAL_IP" ] && EXT_LINE="$PUB/$LOCAL_IP"
fi

NEW="$(mktemp)"
{
  echo "# Собрано install-turn.sh: общий coturn для VAV и BAG. Не удаляйте строки user= и static-auth-secret."
  echo "listening-port=3478"
  echo "external-ip=$EXT_LINE"
  echo "min-port=49160"
  echo "max-port=49300"
  echo "fingerprint"
  echo "lt-cred-mech"
  echo "realm=vav"
  [ -n "$USERS" ] && echo "$USERS"
  echo "use-auth-secret"
  echo "static-auth-secret=$SECRET"
  echo "user-quota=20"
  echo "total-quota=400"
  echo "no-tls"
  echo "no-dtls"
  echo "no-cli"
  echo "no-multicast-peers"
  [ -n "$LOCAL_IP" ] && echo "allowed-peer-ip=$LOCAL_IP"
  echo "denied-peer-ip=0.0.0.0-0.255.255.255"
  echo "denied-peer-ip=10.0.0.0-10.255.255.255"
  echo "denied-peer-ip=100.64.0.0-100.127.255.255"
  echo "denied-peer-ip=127.0.0.0-127.255.255.255"
  echo "denied-peer-ip=169.254.0.0-169.254.255.255"
  echo "denied-peer-ip=172.16.0.0-172.31.255.255"
  echo "denied-peer-ip=192.168.0.0-192.168.255.255"
} > "$NEW"

if [ -f "$CONF" ] && ! cmp -s "$NEW" "$CONF"; then
  BAK="$CONF.bak-$(date +%Y%m%d-%H%M%S)"; cp -p "$CONF" "$BAK"; echo "Прежний конфиг сохранён: $BAK"
fi
install -m 640 "$NEW" "$CONF"; rm -f "$NEW"
getent group turnserver >/dev/null 2>&1 && chgrp turnserver "$CONF" 2>/dev/null || true

[ -z "$DRY" ] && { [ -f /etc/default/coturn ] && sed -i 's/^#\?TURNSERVER_ENABLED=.*/TURNSERVER_ENABLED=1/' /etc/default/coturn || true; }

# ---------- устойчивость: сервисы всегда поднимаются сами ----------
mkdir -p "$SYSD/coturn.service.d" "$SYSD/bag.service.d"
cat > "$SYSD/coturn.service.d/restart.conf" <<UNIT
[Unit]
StartLimitIntervalSec=0
[Service]
Restart=always
RestartSec=2
LimitNOFILE=65535
UNIT
cat > "$SYSD/bag.service.d/restart.conf" <<UNIT
[Unit]
StartLimitIntervalSec=0
[Service]
Restart=always
RestartSec=2
LimitNOFILE=65535
Environment=NODE_OPTIONS=--max-old-space-size=256
UNIT
cat > "$DROPIN" <<UNIT
[Service]
Environment="TURN_SECRET=${SECRET}"
Environment="TURN_URLS=turn:${DOMAIN}:3478?transport=udp,turn:${DOMAIN}:3478?transport=tcp"
UNIT
chmod 600 "$DROPIN"

# сторож: раз в минуту поднимает остановившиеся сервисы и перезапускает BAG, если он «завис» (не отвечает на /health)
WATCH="${WATCH_BIN:-/usr/local/bin/bag-watch.sh}"
cat > "$WATCH" <<'WATCH'
#!/usr/bin/env bash
for s in coturn bag vav; do
  systemctl cat "$s.service" >/dev/null 2>&1 || continue
  systemctl is-active --quiet "$s" || { logger -t bag-watch "$s не работает — запускаю"; systemctl restart "$s"; }
done
if systemctl is-active --quiet bag; then
  ok=0
  for u in https://127.0.0.1:8443/health http://127.0.0.1:8081/health http://127.0.0.1:8443/health; do
    curl -ksf --max-time 5 "$u" >/dev/null 2>&1 && { ok=1; break; }
  done
  F=/run/bag-watch.fail
  if [ "$ok" = 1 ]; then rm -f "$F"; else
    n=$(( $(cat "$F" 2>/dev/null || echo 0) + 1 )); echo "$n" > "$F"
    [ "$n" -ge 2 ] && { logger -t bag-watch "bag не отвечает на /health — перезапуск"; rm -f "$F"; systemctl restart bag; }
  fi
fi
WATCH
chmod 755 "$WATCH"
cat > "$SYSD/bag-watch.service" <<UNIT
[Unit]
Description=BAG/VAV watchdog
[Service]
Type=oneshot
ExecStart=$WATCH
UNIT
cat > "$SYSD/bag-watch.timer" <<UNIT
[Unit]
Description=BAG/VAV watchdog every minute
[Timer]
OnBootSec=60
OnUnitActiveSec=60
[Install]
WantedBy=timers.target
UNIT

if command -v ufw >/dev/null 2>&1 && ufw status 2>/dev/null | grep -q "Status: active"; then
  run ufw allow 3478/tcp; run ufw allow 3478/udp; run ufw allow 49160:49300/udp
fi

run systemctl daemon-reload
run systemctl enable coturn bag-watch.timer
run systemctl restart coturn
run systemctl restart bag
run systemctl start bag-watch.timer
if [ -z "$DRY" ]; then
  sleep 3
  systemctl is-active --quiet coturn || { echo "coturn не запустился — возвращаю прежний конфиг"; journalctl -u coturn -n 20 --no-pager; ls "$CONF".bak-* 2>/dev/null | tail -1 | xargs -r -I{} cp {} "$CONF"; systemctl restart coturn; exit 1; }
  systemctl is-active --quiet bag || { echo "bag не запустился"; journalctl -u bag -n 20 --no-pager; exit 1; }
fi

echo
echo "Готово. coturn: $([ -n "$DRY" ] && echo dry || systemctl is-active coturn), bag: $([ -n "$DRY" ] && echo dry || systemctl is-active bag), vav: $([ -n "$DRY" ] && echo dry || systemctl is-active vav 2>/dev/null || true)"
echo "Постоянный пользователь VAV в конфиге: $([ -n "$USERS" ] && echo да || echo нет). Секрет общий для VAV и BAG."
echo "Откройте у хостера (если есть внешний firewall) порты: 3478 TCP+UDP, 49160-49300 UDP, 8443 TCP, 443 TCP."
