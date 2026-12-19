#!/usr/bin/env bash
# Включает wss:// для BAG с бесплатным сертификатом Let's Encrypt.
# Использование:  bash /opt/bag/server/install-tls.sh bag-имя.duckdns.org
# Требуется: домен, указывающий на IP этого сервера; свободный порт 80 (нужен только для выдачи/продления сертификата).
set -euo pipefail
DOMAIN="${1:?Укажите домен: install-tls.sh ваш-домен}"
TLS_PORT="${TLS_PORT:-8443}"

if ss -ltn | grep -qE '[:.]80\s'; then echo "Порт 80 занят — освободите его на время выдачи сертификата или используйте другой способ."; exit 1; fi
apt-get update -y && apt-get install -y certbot

mkdir -p /var/lib/bag/tls /etc/letsencrypt/renewal-hooks/deploy
cat > /etc/letsencrypt/renewal-hooks/deploy/bag.sh <<HOOK
#!/usr/bin/env bash
L=/etc/letsencrypt/live/$DOMAIN
cp "\$L/fullchain.pem" /var/lib/bag/tls/fullchain.pem
cp "\$L/privkey.pem" /var/lib/bag/tls/privkey.pem
chown -R nobody:nogroup /var/lib/bag/tls
chmod 600 /var/lib/bag/tls/privkey.pem
systemctl restart bag
HOOK
chmod +x /etc/letsencrypt/renewal-hooks/deploy/bag.sh

if command -v ufw >/dev/null && ufw status | grep -q "Status: active"; then ufw allow 80/tcp; ufw allow "$TLS_PORT"/tcp; fi

# настройка сервиса ДО выдачи сертификата не нужна: hook перезапустит bag после копирования файлов
mkdir -p /etc/systemd/system/bag.service.d
cat > /etc/systemd/system/bag.service.d/tls.conf <<CONF
[Service]
Environment=PORT=$TLS_PORT HOST=0.0.0.0 TLS_CERT=/var/lib/bag/tls/fullchain.pem TLS_KEY=/var/lib/bag/tls/privkey.pem
CONF
systemctl daemon-reload

certbot certonly --standalone -d "$DOMAIN" --non-interactive --agree-tos --register-unsafely-without-email \
  --deploy-hook /etc/letsencrypt/renewal-hooks/deploy/bag.sh
sleep 1
systemctl --no-pager status bag | head -5
echo
echo "Готово. Адрес для приложения:  wss://$DOMAIN:$TLS_PORT"
echo "Проверка: curl https://$DOMAIN:$TLS_PORT/health"
