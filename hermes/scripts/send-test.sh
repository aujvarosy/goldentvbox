#!/usr/bin/env bash
# Send a signed test "help_requested" webhook exactly as the TV box's Help app does.
# Usage: ./send-test.sh [url] [secret-file]
set -euo pipefail
URL="${1:-http://127.0.0.1:8644/webhooks/tvbox-help}"
SECRET="$(cat "${2:-$(dirname "$0")/webhook-secret}")"
BODY='{"event_type":"help_requested","device":"TEST - not a real request","message":"Test from send-test.sh. Nobody pressed Help.","time":"'"$(date +%Y-%m-%dT%H:%M:%S%z)"'","model":"test","android":"12","tailscale_ip":"100.64.0.10","lan_ip":"192.168.1.50","tailscale_was_up":true,"tailscale_up_now":true,"tailscale_connect_sent":false,"uptime_minutes":1,"free_storage_mb":2600}'
TS="$(date +%s)"
SIG="$(printf '%s.%s' "$TS" "$BODY" | openssl dgst -sha256 -hmac "$SECRET" | awk '{print $NF}')"
curl -sS -m 20 -w '\nHTTP %{http_code}\n' -X POST "$URL" \
  -H 'Content-Type: application/json; charset=utf-8' \
  -H "X-Webhook-Timestamp: $TS" -H "X-Webhook-Signature-V2: $SIG" \
  -H "X-Request-ID: test-$TS" --data-binary "$BODY"
