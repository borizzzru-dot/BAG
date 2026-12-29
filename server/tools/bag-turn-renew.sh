#!/bin/sh
# Certbot deploy hook for the dedicated BAG TURN TLS certificate.
set -eu
lineage=/etc/letsencrypt/live/bag.al29bag.site
[ "${RENEWED_LINEAGE:-}" = "$lineage" ] || exit 0
dir=/etc/coturn-bag-tls
install -d -o root -g turnserver -m 750 "$dir"
# Copy to temporary paths first; replace both files only after validation.
tmp=$(mktemp -d "$dir/.renew.XXXXXX")
trap 'rm -rf -- "$tmp"' EXIT HUP INT TERM
install -o root -g turnserver -m 640 "$lineage/fullchain.pem" "$tmp/fullchain.pem"
install -o root -g turnserver -m 640 "$lineage/privkey.pem" "$tmp/privkey.pem"
openssl x509 -in "$tmp/fullchain.pem" -checkend 86400 -noout >/dev/null
openssl x509 -in "$tmp/fullchain.pem" -noout -pubkey >"$tmp/cert.pub"
openssl pkey -in "$tmp/privkey.pem" -pubout >"$tmp/key.pub"
cmp -s "$tmp/cert.pub" "$tmp/key.pub"
mv -f "$tmp/fullchain.pem" "$dir/fullchain.pem"
mv -f "$tmp/privkey.pem" "$dir/privkey.pem"
systemctl try-restart coturn.service
