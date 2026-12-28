#!/usr/bin/env bash
# Creates the local .env file: random passwords + Atlassian's public 3-hour test license.
set -euo pipefail
cd "$(dirname "$0")/.."
[ -f .env ] && { echo ".env already exists"; exit 0; }
URL=https://developer.atlassian.com/platform/marketplace/timebomb-licenses-for-testing-server-apps/
LICENSE=$(curl -fsSL "$URL" | python3 -I -c '
import re, sys
# The page embeds its markdown source as JSON; line breaks are the two-character sequence \n.
m = re.search(r"10 user Bitbucket Data Center license, expires in 3 hours\*\*(?:\\n)+```bash\\n(.*?)\\n```", sys.stdin.read())
print(m.group(1).replace("\\n", "") if m else "")')
[ "${#LICENSE}" -gt 200 ] || { echo "Could not read the license: $URL" >&2; exit 1; }
umask 077
cat > .env <<EOF
DB_PASSWORD=$(openssl rand -hex 16)
ADMIN_PASSWORD=$(openssl rand -hex 12)
TEST_USER_PASSWORD=$(openssl rand -hex 12)
BITBUCKET_LICENSE=$LICENSE
EOF
echo ".env created"
