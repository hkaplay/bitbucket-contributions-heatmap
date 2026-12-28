#!/usr/bin/env bash
# Signs the jar in target/ and uploads it to the local Bitbucket through UPM.
# The signature check is on: the key lives in docker/signing/, the certificate goes into the container's truststore volume.
set -euo pipefail
cd "$(dirname "$0")/.."
BASE=http://localhost:7990
KEY_NAME=dev.kaplay.bitbucket.bitbucket-contributions
PASS=$(grep '^ADMIN_PASSWORD=' .env | cut -d= -f2-)
JAR=$(ls target/bitbucket-contributions-*.jar | grep -vE 'sources|tests' | head -1)
K=docker/signing; CRT=$K/dev.pem
AUTH=$(mktemp); trap 'rm -f "$AUTH"' EXIT          # keep the password out of the process list
printf 'user = "admin:%s"\n' "$PASS" > "$AUTH"

if [ ! -f "$K/dev.key" ]; then
  mkdir -p "$K"; (umask 077; openssl genpkey -algorithm ed25519 -out "$K/dev.key")
  cat > "$K/dev.cfg" <<'EOF'
[req]
distinguished_name = dn
x509_extensions = v3
prompt = no
[dn]
CN = Contributions Heatmap Local Dev
[v3]
subjectKeyIdentifier = hash
authorityKeyIdentifier = keyid:always,issuer
basicConstraints = critical, CA:true
keyUsage = critical, digitalSignature
extendedKeyUsage = critical, codeSigning
EOF
  openssl req -new -x509 -days 700 -key "$K/dev.key" -config "$K/dev.cfg" -extensions v3 -out "$CRT"
fi
docker compose exec -T -u root bitbucket sh -c \
  'umask 022; mkdir -p /opt/upmconfig/truststore && cat > /opt/upmconfig/truststore/dev-signing.pem' < "$CRT"
openssl pkeyutl -sign -inkey "$K/dev.key" -rawin -in "$JAR" -out target/plugin.sig
SIG="{\"signature\":\"$(openssl base64 -A -in target/plugin.sig)\"}"
[ "${UNSIGNED:-}" = 1 ] && SIG="{}"   # to test that unsigned uploads are rejected

TOKEN=$(curl -fsS -K "$AUTH" -D - -o /dev/null -H 'Accept: application/vnd.atl.plugins.installed+json' \
  "$BASE/rest/plugins/1.0/?os_authType=basic" | tr -d '\r' | awk 'tolower($1)=="upm-token:"{print $2}')
RESP=$(curl -sS -K "$AUTH" -H 'Accept: application/json' -F "plugin=@$JAR" --form-string "signature=$SIG" --form-string type=jar \
  "$BASE/rest/plugins/1.0/?token=$TOKEN")
RESP=$(printf '%s' "$RESP" | sed -E 's#</?textarea>##g')
LINK=$(printf '%s' "$RESP" | python3 -I -c 'import json,sys
try: print(json.load(sys.stdin)["links"]["self"])
except Exception: pass')
[ -n "$LINK" ] || { echo "Upload rejected: $RESP" >&2; exit 1; }
for _ in $(seq 1 60); do
  R=$(curl -sS -L -K "$AUTH" "$BASE$LINK")
  case "$R" in
    *'"enabled":true'*|*'"enabled":false'*) break;;
    *rror*) echo "Installation failed: $R" >&2; exit 1;;
  esac
  sleep 1
done
curl -sS -K "$AUTH" "$BASE/rest/plugins/1.0/$KEY_NAME-key" | python3 -I -c 'import json,sys
p=json.load(sys.stdin); print(p["name"], p["version"], "enabled=%s" % p["enabled"])
bad=[m["key"] for m in p.get("modules",[]) if not m["enabled"]]
print("disabled modules:", bad or "none"); sys.exit(0 if p["enabled"] and not bad else 1)'
