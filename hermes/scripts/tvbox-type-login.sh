#!/usr/bin/env bash
# Type one of the viewer's saved logins into whatever text box has focus on the TV box, without ever
# printing it. The caller (the bot) only names the service and the field.
#
#   tvbox-type-login.sh <service> user|pass [--enter]
#   tvbox-type-login.sh <service> user|pass --youtube   # only on YouTube's own sign-in pages (email
#                                                        # or password), with the "1" key highlighted
#   tvbox-type-login.sh --list                 # service names only
#
# Logins live in logins.ini beside this script (mode 600); override with LOGINS_FILE.
# Box address: TV_HOST, for example 100.x.y.z:5555.
set -euo pipefail
FILE="${LOGINS_FILE:-$(dirname "$0")/logins.ini}"
HOST="${TV_HOST:-}"
[ -r "$FILE" ] || { echo "ERROR: cannot read the logins file"; exit 1; }

if [ "${1:-}" = "--list" ]; then
  sed -n 's/^\[\([a-z0-9-]*\)\][[:space:]]*$/\1/p' "$FILE"
  exit 0
fi

SERVICE="${1:-}"; FIELD="${2:-}"; ENTER="${3:-}"
[ -n "$HOST" ] || { echo "ERROR: set TV_HOST to the box, for example 100.x.y.z:5555"; exit 1; }
[[ "$SERVICE" =~ ^[a-z0-9-]+$ ]] || { echo "ERROR: usage: $0 <service> user|pass [--enter]"; exit 1; }
[ "$FIELD" = user ] || [ "$FIELD" = pass ] || { echo "ERROR: field must be user or pass"; exit 1; }

# Value of FIELD inside [SERVICE]: everything after the first "=", minus a trailing CR.
VALUE="$(awk -v s="[$SERVICE]" -v f="$FIELD" '
  /^[[:space:]]*\[/ { sub(/[[:space:]]+$/, ""); insec = ($0 == s); next }
  insec && index($0, f "=") == 1 { v = substr($0, length(f) + 2); sub(/\r$/, "", v); print v; exit }
' "$FILE")"
[ -n "$VALUE" ] || { echo "ERROR: no $FIELD saved for $SERVICE"; exit 1; }
if LC_ALL=C grep -q '[^ -~]' <<<"$VALUE"; then
  echo "ERROR: the saved $FIELD has a character the TV cannot be sent (only plain keyboard characters work)"; exit 1
fi

# YouTube's own sign-in page (a web page inside the app) mishandles typed symbols: "@" arrives as
# "2", "." can arrive as "¾", and capitals lose their Shift. Its on-screen keyboard keys do work.
# With --youtube, lower-case letters and digits are typed as usual and every symbol or capital is
# pressed on that keyboard with the D-pad: from the "1" key to the key and back to "1", so the
# highlight ends where it started. A capital is the Shift key (right of "@", one press affects
# only the next key) followed by the letter.
#   1 2 3 4 5 6 7 8 9 0
#   q w e r t y u i o p
#   a s d f g h j k l @
#   z x c v b n m _ - .
if [ "$ENTER" = "--youtube" ]; then
  [[ "$VALUE" =~ ^[A-Za-z0-9@._-]+$ ]] || { echo "ERROR: the saved $FIELD has a character YouTube's keyboard lacks"; exit 1; }
  rows=("1234567890" "qwertyuiop" "asdfghjkl@" "zxcvbnm_-.")
  rep() { local out="" i; for ((i = 0; i < $2; i++)); do out+="$1 "; done; printf '%s' "$out"; }
  run=""
  flush() { [ -z "$run" ] || adb -s "$HOST" shell "input text '$run'" >/dev/null; run=""; }
  key() {  # $1 = row, $2 = column, counted from the "1" key
    adb -s "$HOST" shell "input keyevent $(rep 20 "$1")$(rep 22 "$2")23" >/dev/null   # down, right, OK
    sleep 0.6
    adb -s "$HOST" shell "input keyevent $(rep 21 "$2")$(rep 19 "$1")" >/dev/null     # left, up: back on "1"
    sleep 0.4
  }
  for ((n = 0; n < ${#VALUE}; n++)); do
    c="${VALUE:n:1}"
    if [[ "$c" =~ [a-z0-9] ]]; then run+="$c"; continue; fi
    flush
    if [[ "$c" =~ [A-Z] ]]; then key 2 10; c="${c,,}"; fi   # Shift, then the letter's own key
    for r in 0 1 2 3; do
      pre="${rows[r]%%"$c"*}"
      [ "$pre" != "${rows[r]}" ] || continue
      key "$r" "${#pre}"
    done
  done
  flush
  echo "OK: typed the $SERVICE $FIELD with YouTube's on-screen keys"
  exit 0
fi

# `input text` turns "%s" into a space and has no way to escape it, so the value is sent in
# pieces that each end at a "%". A real space is sent as "%s". Each piece is single-quoted for
# the box's shell.
send() {
  local piece="${1// /%s}"
  adb -s "$HOST" shell "input text '${piece//\'/\'\\\'\'}'" >/dev/null
}
rest="$VALUE"
while [[ "$rest" == *%* ]]; do
  head="${rest%%\%*}"
  send "$head%"
  rest="${rest#*%}"
done
[ -z "$rest" ] || send "$rest"
[ "$ENTER" != "--enter" ] || adb -s "$HOST" shell input keyevent ENTER >/dev/null
echo "OK: typed the $SERVICE $FIELD"
