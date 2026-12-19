#!/usr/bin/env bash
# Open a title's page in one of the viewer's apps for an Ask To Watch request, but only when that
# request is still the one she wants. She may have asked for something else, or pressed "Stop
# looking", while Hermes was searching; then this does nothing.
#
#   tvbox-ask-open.sh <request_code> <package> <url>      # stop the app, open the link in it
#   tvbox-ask-open.sh <request_code> --none ["note"]      # tell her it could not be found
#   tvbox-ask-open.sh <request_code> --check              # only say whether it is still wanted
#
# Last line: "OK: ..." (exit 0), "CANCELLED: ..." (exit 3: do nothing more on the TV), or
# "ERROR: ..." (exit 1). Box address: TV_HOST, for example 100.x.y.z:5555.
set -uo pipefail
HOST="${TV_HOST:?set TV_HOST to the box, for example 100.x.y.z:5555}"
A=(adb -s "$HOST")
CODE="${1:-}"; WHAT="${2:-}"; ARG="${3:-}"
[[ "$CODE" =~ ^[0-9]{4}$ ]] || { echo "ERROR: usage: $0 <request_code> <package> <url> | --none [note] | --check"; exit 1; }

adb connect "$HOST" >/dev/null 2>&1
[ "$("${A[@]}" shell echo ok 2>/dev/null | tr -d '\r\n')" = ok ] || { echo "ERROR: could not reach the TV box"; exit 1; }
# Written by the Ask app; missing or empty means no request is waiting.
CUR="$("${A[@]}" shell 'cat /sdcard/Android/data/app.tvbox.ask/files/request_code 2>/dev/null; echo' | tr -d '\r\n ')"
if [ "$CUR" != "$CODE" ]; then
  echo "CANCELLED: request $CODE is no longer wanted (she asked for something else or stopped). Do nothing more on the TV for it."
  exit 3
fi

case "$WHAT" in
  --check)
    echo "OK: request $CODE is still wanted" ;;
  --none)
    NOTE="${ARG//[\'\"\\\`\$]/}"
    if [ -n "$NOTE" ]; then
      "${A[@]}" shell "am start -n app.tvbox.ask/.AskActivity --es result none --es note '$NOTE' --es code $CODE" >/dev/null
    else
      "${A[@]}" shell "am start -n app.tvbox.ask/.AskActivity --es result none --es code $CODE" >/dev/null
    fi
    echo "OK: told her it could not be found" ;;
  *)
    [[ "$WHAT" =~ ^[a-zA-Z0-9_.]+$ ]] || { echo "ERROR: bad package name"; exit 1; }
    URL_OK='^https://[A-Za-z0-9._~:/?#@!&=%+,;-]+$'
    [[ "$ARG" =~ $URL_OK ]] || { echo "ERROR: the address must be a plain https:// link"; exit 1; }
    "${A[@]}" shell pm path "$WHAT" 2>/dev/null | grep -q package: || { echo "ERROR: $WHAT is not installed on the box"; exit 1; }
    # An app that is already running ignores the link, so it is stopped first.
    "${A[@]}" shell am force-stop "$WHAT"
    OUT="$("${A[@]}" shell "am start -a android.intent.action.VIEW -d '$ARG' -p $WHAT" 2>&1)"
    if grep -q -i -E "Error|unable to resolve|not found" <<<"$OUT"; then
      echo "ERROR: $WHAT did not accept the link"; exit 1
    fi
    echo "OK: opened the link in $WHAT. Wait 12 s, then take one screenshot." ;;
esac
