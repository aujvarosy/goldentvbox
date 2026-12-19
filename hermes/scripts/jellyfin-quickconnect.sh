#!/usr/bin/env bash
# Sign the viewer in to Jellyfin on the TV box by approving the 6-digit Quick Connect code shown on the TV.
# Usage: jellyfin-quickconnect.sh <code>      e.g. jellyfin-quickconnect.sh "757 437"
# Reads JF_URL, JF_USER and JF_PASS from jellyfin.env beside this script. Prints OK or ERROR.
set -euo pipefail
CODE="$(printf '%s' "${1:?usage: jellyfin-quickconnect.sh <6-digit code>}" | tr -cd '0-9')"
[ "${#CODE}" -eq 6 ] || { echo "ERROR: the code must be 6 digits, got '${1}'"; exit 2; }
set -a; . "$(dirname "$0")/jellyfin.env"; set +a
AUTH='MediaBrowser Client="Hermes TV support", Device="bot", DeviceId="hermes-tvbox-support", Version="1.0"'
BODY="$(python3 -c 'import json,os;print(json.dumps({"Username":os.environ["JF_USER"],"Pw":os.environ["JF_PASS"]}))')"
LOGIN="$(curl -sS -m 15 -X POST "$JF_URL/Users/AuthenticateByName" -H 'Content-Type: application/json' -H "Authorization: $AUTH" --data "$BODY")" \
  || { echo "ERROR: could not reach Jellyfin at $JF_URL"; exit 1; }
TOKEN="$(printf '%s' "$LOGIN" | python3 -c 'import json,sys;print(json.load(sys.stdin)["AccessToken"])' 2>/dev/null)" \
  || { echo "ERROR: Jellyfin refused the login for $JF_USER (password changed?)"; exit 1; }
HTTP="$(curl -sS -m 15 -o /tmp/jf-qc.out -w '%{http_code}' -X POST "$JF_URL/QuickConnect/Authorize?code=$CODE" -H "Authorization: $AUTH, Token=\"$TOKEN\"")"
if [ "$HTTP" = 200 ] && grep -qi true /tmp/jf-qc.out; then
  echo "OK: code $CODE approved for $JF_USER. The TV signs in within about 10 seconds."
else
  echo "ERROR: Jellyfin did not accept code $CODE (HTTP $HTTP: $(head -c 200 /tmp/jf-qc.out)). The code may have expired: take a new screenshot and use the code shown now."
  exit 1
fi
