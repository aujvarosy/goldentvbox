# Golden Box TV

A remote help button and voice search for an Android TV box you manage for someone else, built for [Jellyfin](https://jellyfin.org), [Hermes](https://github.com/NousResearch/hermes-agent), and [Tailscale](https://tailscale.com).

Two small, dependency-free Java apps sideloaded over ADB (built for an onn 4K box on Android 12):

- **Help** (`support-app/`) — pick the broken app, ping your bot over a webhook, and let it inspect the box over ADB and reply on screen.
- **Ask To Watch** (`ask-app/`) — say a title to search Jellyfin as posters. If it isn't there, your bot can look in other streaming apps and open it. Daily shows can jump straight to an episode row with the newest selected.

Only tested end-to-end with Hermes (using its "generic V2" HMAC-signed webhooks). Other receivers that match the contract below should work, but haven't been tried.

If you're setting this up with a coding agent, point it at [`AGENTS.md`](AGENTS.md) and this README.

| Ask To Watch, first in the dock | Help, in the app grid |
| --- | --- |
| ![Home screen with Ask To Watch](docs/0-home-ask-to-watch.png) | ![Home screen with Help](docs/1-home-help.png) |

| Pick the app | The bot is looking | Fixed |
| --- | --- | --- |
| ![Help picker](docs/2-help-picker.png) | ![Looking](docs/3-looking.png) | ![Good to go](docs/4-good-to-go.png) |

## ADB stays on

This setup relies on ADB debugging staying enabled permanently — the bot connects over port 5555 and replies via `adb shell am start`. With `WRITE_SECURE_SETTINGS` granted, the Help app (`Access.java`) turns Developer options and ADB back on if they're disabled, and stops Android expiring approved keys after 7 days.

Anyone who reaches port 5555 with an approved key has full control of the box:

- Keep the box and bot on a private network (Tailscale). Never expose port 5555.
- Only approve machines you trust.
- If you're not okay with that, don't install the Help app (or skip granting `WRITE_SECURE_SETTINGS`).

On the onn 4K box, USB debugging enables network ADB too. Other boxes may have a separate switch.

## Setup

These apps are meant to sit on top of [cleanyourtv](https://github.com/Gathin23/cleanyourtv) (`com.gathin.tvhome`), though they also work under any other launcher. Clone cleanyourtv next to this repo — nothing from it is vendored here.

1. Follow cleanyourtv's README to strip the stock launcher and install `com.gathin.tvhome`.
2. Set up the bot side using [`hermes/README.md`](hermes/README.md) so you have a webhook secret and routes ready.
3. Configure both apps (below), build and install them, and grant the three permissions.
4. Optionally apply `theme/` via cleanyourtv to put Ask To Watch in the dock and on a remote button.

### Configuration

Copy each app's `config.example.xml` to `app/src/main/res/values/config.xml` (git-ignored) and edit it before building. If you skip the copy, the first build creates `config.xml` from the example.

Values in `config.xml` are compiled into the APK in readable form. Don't share built APKs, and give Ask To Watch its own non-admin Jellyfin account.

| Setting | App | What it does |
| --- | --- | --- |
| `webhook_url`, `webhook_url_diagnose` | Help | Endpoints for help requests. Leave `webhook_url` empty to skip sending and show the "call" screen. |
| `webhook_url_ask` | Ask | Fallback webhook for titles missing from Jellyfin. Leave empty to disable. |
| `webhook_secret` | both | HMAC signing secret (leave empty to send unsigned). |
| `contact_name`, `contact_phone` | both | Name shown on status screens, and phone number shown when sending fails. |
| `device_name` | both | Box name sent in webhook payloads. |
| `look_timeout_seconds` | Help | How long to wait for the bot before switching to "Contacting…" (default `300`). |
| `tailscale_wait_seconds` | Help | How long to wait after asking Tailscale to connect (default `25`). |
| `help_first`, `hidden_from_help` | Help | Apps pinned to the top of the Help picker, and apps excluded from it. |
| `jellyfin_url`, `jellyfin_user`, `jellyfin_password` | Ask | Jellyfin server and search account. |
| `player_package`, `player_activity` | Ask | App launched for a Jellyfin item (default: [Wholphin](https://github.com/damontecres/Wholphin)). |
| `player_play_action` | Ask | Playback intent action for episodes. Leave empty to open the item page instead. |
| `shortcuts` | Ask | Phrases that jump straight to a URL in one app: `phrase\|package\|url` (optional `\|reset`). |
| `max_results` | Ask | Max posters returned per search (default `12`). |
| `episode_shows`, `episode_count` | Ask | Exact Jellyfin show names that open an episode row instead of the show page, and how many episodes to fetch. |
| `other_apps_timeout_seconds` | Ask | How long to wait for the bot's fallback search (default `180`). |

### Build and install

With Docker and `adb` connected:

```sh
./build-and-install.sh support-app                # USB
./build-and-install.sh ask-app 100.x.y.z:5555     # Tailscale, after `adb connect`
SKIP_INSTALL=1 ./build-and-install.sh ask-app     # build only
```

The first run builds the image in `docker/` (JDK 17, Android SDK 34). The debug signing key lives in the `tvbox-gradle` Docker volume — don't delete it, or updates won't install over the existing app.

Without Docker (JDK 17 + Android SDK installed): `cd ask-app && ./gradlew assembleRelease`.

Once after installing, grant the permissions a TV can't prompt for:

```sh
adb shell pm grant app.tvbox.ask android.permission.RECORD_AUDIO
adb shell pm grant app.tvbox.support android.permission.WRITE_SECURE_SETTINGS
adb shell appops set app.tvbox.support SYSTEM_ALERT_WINDOW allow
```

### Home screen theme

`theme/config.json` adapts cleanyourtv's **glass** theme with three changes:

- `dock_apps` — puts Ask To Watch first, followed by the Jellyfin player and YouTube (Help stays in the app grid).
- `app_keys` — maps onn remote buttons (`KEYCODE_BUTTON_4` / Netflix → Ask To Watch, plus YouTube and Settings). Requires cleanyourtv's key helper (`HOME_KEY_SERVICE=1`).
- `greeting_name` — optional name after the greeting (`GOOD EVENING, SAM`).

If a 2 GB box feels sluggish, set `advanced_effects` to `false`.

From the cleanyourtv directory:

```sh
cp themes/glass/wallpaper.jpg ../goldentvbox/theme/
TV_HOST=100.x.y.z:5555 tools/theme.sh ../goldentvbox/theme
TV_HOST=100.x.y.z:5555 tools/theme.sh --reset
```

## Help (`app.tvbox.support`)

1. Shows an app picker plus "Something else".
2. Checks Tailscale (broadcasts a connect intent if it's down), then POSTs to `webhook_url`. If that succeeds, it POSTs the same body to `webhook_url_diagnose`.
3. Once `webhook_url_diagnose` accepts, it shows *"Please don't touch the remote while I look"* and keeps a matching overlay banner on top of whatever app the bot opens.
4. Reply by restarting the activity:

```sh
adb shell am start -n app.tvbox.support/.MainActivity --es result ok --es code 1234
adb shell am start -n app.tvbox.support/.MainActivity --es result contact --es code 1234
```

`ok` shows "You are good to go!"; anything else shows "Contacting `<contact_name>`". `--es note "..."` replaces the second line. Answers with a stale `code` are ignored.

If no reply arrives within `look_timeout_seconds`, it falls back to "Contacting". If `webhook_url` fails three times, it tells the viewer to phone instead.

Payload:

```json
{
  "event_type": "help_requested",
  "device": "...", "app_label": "...", "app_package": "...",
  "request_code": "1234", "message": "...", "time": "...",
  "model": "...", "android": "...",
  "tailscale_ip": "...", "lan_ip": "...",
  "tailscale_was_up": true, "tailscale_up_now": true, "tailscale_connect_sent": false,
  "adb_enabled": true, "adb_guard": true,
  "uptime_minutes": 0, "free_storage_mb": 0
}
```

## Ask To Watch (`app.tvbox.ask`)

| Listening | Matches from Jellyfin | Found in another app |
| --- | --- | --- |
| ![Listening](docs/5-ask-listening.png) | ![Results](docs/6-ask-results.png) | ![Found it](docs/7-ask-found.png) |

Opens straight into listening and shows *"I heard: …"*, then displays Jellyfin matches as posters. OK opens the title in your player app.

If there's no match (or the viewer chooses "look in my other apps"), it POSTs to `webhook_url_ask` and waits `other_apps_timeout_seconds`. The bot can update the screen before launching the app:

```sh
adb shell am start -n app.tvbox.ask/.AskActivity --es result opening --es note "Found it on ..." --es code 1234
adb shell am start -n app.tvbox.ask/.AskActivity --es result none --es code 1234
```

Payload:

```json
{
  "event_type": "ask_other_apps",
  "device": "...", "query": "...", "heard": "...",
  "request_code": "1234", "time": "...", "model": "..."
}
```

The active `request_code` is also written to `/sdcard/Android/data/app.tvbox.ask/files/request_code` and cleared if the search is cancelled or replaced, so the bot can double-check before opening anything.

### Episode chooser (`episode_shows`)

For daily shows, listing exact Jellyfin names in `episode_shows` skips the show page and opens a horizontal row of up to `episode_count` episodes sorted by air date, oldest to newest, with the newest pre-selected.

| Newest selected | Earlier episode |
| --- | --- |
| ![Episodes, newest selected](docs/8-ask-episodes.png) | ![Episodes, an earlier one selected](docs/9-ask-episodes-earlier.png) |

OK plays via `player_play_action` (resuming if partially watched). If fetching episodes fails, it falls back to opening the show's page.

### Testing and mic quirks

Skip the microphone when testing over ADB:

```sh
adb shell am start -n app.tvbox.ask/.AskActivity --es say "a title"
```

Log tags: `TvAsk` and `TvSupport`.

Google's remote service only enables the remote's mic right after a key press. Launching the app counts; if it doesn't, the screen prompts for OK first. The remote's built-in mic button doesn't emit a remappable key event, so map another button (like Netflix) in your launcher instead.

## Webhook signing

Requests are HTTP `POST` with JSON bodies and these headers:

- `X-Webhook-Timestamp` — Unix seconds
- `X-Webhook-Signature-V2` — hex HMAC-SHA256 of `<timestamp>.<body>`, keyed with `webhook_secret`
- `X-Request-ID` — unchanged across retries of one request for deduplication

Any 2xx counts as accepted. URLs use plain HTTP because traffic is expected to stay inside Tailscale — don't point them at a public address.

## Bot & secrets

- [`hermes/README.md`](hermes/README.md) — Hermes skill, helper scripts, and the three webhook routes.
- [`docs/SECRETS.md`](docs/SECRETS.md) — secret layout, keeping logins out of the bot's context, limitations, and rotation steps.

## License

[MIT](LICENSE). `theme/` is adapted from [cleanyourtv](https://github.com/Gathin23/cleanyourtv)'s glass theme (MIT).
