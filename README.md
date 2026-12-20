# Golden Box TV

A help button and voice search for your technically challenged friends and family, running on your own infrastructure.

Designed to work with three things you run yourself: [Jellyfin](https://jellyfin.org) for the
movies and shows, [Hermes](https://github.com/NousResearch/hermes-agent) as the bot that
answers help requests, and [Tailscale](https://tailscale.com) as the private network between
the box and your server.

> **Setting this up with an AI assistant?** Point your AI or coding agent at this repository
> and ask it to get you started. [`AGENTS.md`](AGENTS.md) tells it how the project is laid out,
> how to build it, and what it must not break; this README gives it the steps in order.

Two small Android TV apps for a streaming box that belongs to someone who is not technical and
is looked after from far away by someone who is:

- **Help** (`support-app/`): a tile on the home screen. The person at the TV picks the app that
  is giving trouble; the box tells the owner's bot, which looks at the box over ADB and answers
  on the TV.
- **Ask To Watch** (`ask-app/`): voice search. Say a title, get the matching movies and shows
  from a Jellyfin server as posters. If Jellyfin does not have it, the bot can find it in the
  other streaming apps and open it there. Shows you flag, such as a daily soap, open on a row
  of their episodes with the newest selected.

Both are plain Java with no libraries, sideloaded over ADB. They were written for an onn 4K
Streaming Box (Android 12) that reaches its owner's server over [Tailscale](https://tailscale.com).

**Tested with [Hermes](https://github.com/NousResearch/hermes-agent)** as the bot, and only
with Hermes: the requests are signed the way its "generic V2" webhook expects, and both the help
flow and the "look in my other apps" search have been run end to end against it. Any other
receiver that accepts the webhooks described below should work, but none has been tried.

| Ask To Watch, first in the dock | Help, in the app grid |
| --- | --- |
| ![Home screen with Ask To Watch](docs/0-home-ask-to-watch.png) | ![Home screen with Help](docs/1-home-help.png) |

The home screen is the cleanyourtv launcher with the theme from `theme/`. Pressing Help:

| Pick the app | The bot is looking | Fixed |
| --- | --- | --- |
| ![Help picker](docs/2-help-picker.png) | ![Looking](docs/3-looking.png) | ![Good to go](docs/4-good-to-go.png) |

## Before you start: ADB stays on

The whole setup depends on **ADB debugging being left switched on, permanently**. The bot has
no other way in: it reaches the box with `adb connect <box>:5555`, and answers the TV with
`adb shell am start ...`. The Help app goes further and turns debugging back on if it is ever
switched off (see "Help").

Anyone who can reach port 5555 on the box and has an approved key controls it completely: they
can install apps, read the screen and press buttons. So:

- Put the box and the bot's computer on a private network such as Tailscale, and never forward
  port 5555 from the internet.
- Approve only the computers that need it (the "Allow USB debugging?" prompt on the TV), and
  keep the bot's ADB key private.
- If that is not acceptable for the person whose TV it is, do not install the Help app.

On the onn box, switching on USB debugging in Developer options was enough for ADB over the
network; other boxes may have a separate network-debugging switch.

## First step: cleanyourtv

These apps are the second half of a setup. Do the first half with
[cleanyourtv](https://github.com/Gathin23/cleanyourtv) before installing them:

1. **Clean the box.** Follow its README to disable the stock home screen, its ads and the apps
   nobody uses, and to install its launcher (`com.gathin.tvhome`) as the home screen.
2. **Install the two apps** from this repository (see "Build and install").
3. **Apply the theme** in `theme/` (see "Home screen theme"), which puts Ask To Watch in the
   dock and on a remote button.

Nothing from cleanyourtv is copied here; clone it next to this repository. The apps also run
under any other launcher, but the theme and the remote button are that launcher's features.

## Settings

Each app reads its settings from `app/src/main/res/values/config.xml`. That file holds server
addresses, a login and the webhook secret, so git ignores it. The shared copy is
`config.example.xml` in each app's folder; the first build copies it into place. Edit the copy,
then rebuild.

| Setting | App | Meaning |
| --- | --- | --- |
| `webhook_url`, `webhook_url_diagnose` | Help | Where a help request is posted. Empty `webhook_url`: nothing is sent and the "please call" screen is shown. |
| `webhook_url_ask` | Ask | Where a title Jellyfin does not have is posted. Empty: that step is left out. |
| `webhook_secret` | both | Signs every request (see below). Empty: sent unsigned. |
| `contact_name`, `contact_phone` | both | Who the screens say has been told, and the number shown when nothing could be sent. |
| `device_name` | both | How the box is named in the request. |
| `jellyfin_url`, `jellyfin_user`, `jellyfin_password` | Ask | The Jellyfin server and the user whose library is searched. |
| `player_package`, `player_activity` | Ask | The app that shows a Jellyfin title's page. Default: [Wholphin](https://github.com/damontecres/Wholphin). |
| `shortcuts` | Ask | Titles that open straight in one app: `what is said\|package\|address`. |
| `episode_shows`, `episode_count` | Ask | Shows that open on a row of their episodes, the newest selected, instead of the show's page: the name as Jellyfin has it. OK on an episode plays it. Meant for daily shows. |
| `player_play_action` | Ask | What tells the player app to play an episode. Empty: its page is opened instead. |
| `help_first`, `hidden_from_help` | Help | Apps listed first in the picker, and apps left out of it. |

Everything in `config.xml` ends up readable inside the APK. Do not share a built APK, and give
the Jellyfin user a login of its own.

## Build and install

With Docker, and `adb` connected to the box:

    ./build-and-install.sh support-app                      # over USB
    ./build-and-install.sh ask-app 100.x.y.z:5555           # over Tailscale, after `adb connect`
    SKIP_INSTALL=1 ./build-and-install.sh ask-app           # build only

The first run builds the image in `docker/` (JDK 17, Android SDK 34). The debug signing key is
kept in the `tvbox-gradle` Docker volume; a build signed with a different key cannot be
installed over the app already on the box.

Without Docker, with JDK 17 and the Android SDK installed: `cd ask-app && ./gradlew assembleRelease`.

Once after installing, grant what the apps cannot ask for on a TV:

    adb shell pm grant app.tvbox.ask android.permission.RECORD_AUDIO
    adb shell pm grant app.tvbox.support android.permission.WRITE_SECURE_SETTINGS
    adb shell appops set app.tvbox.support SYSTEM_ALERT_WINDOW allow

## Home screen theme

`theme/config.json` is a theme for the cleanyourtv launcher. It is that project's **glass**
theme (dark navy wallpaper, frosted-glass dock, icon-only Wi-Fi and Settings buttons, a glow in
the focused app's colour) with three things changed:

- **`dock_apps`**: Ask To Watch is the first tile in the dock, then the Jellyfin player and
  YouTube. Change the list to the apps the person uses most. Help stays in the grid below.
- **`app_keys`**: remote buttons that open an app. On the onn remote the Netflix button
  (`KEYCODE_BUTTON_4`) opens Ask To Watch, and the YouTube and gear buttons, which only the
  stock home screen answered, work again. Other remotes send other keys.
- **`greeting_name`**: a name after the greeting ("GOOD EVENING, SAM"). Empty: no name.

Apply it from the cleanyourtv folder, after copying the glass wallpaper beside the config:

    cp themes/glass/wallpaper.jpg ../goldentvbox/theme/
    TV_HOST=100.x.y.z:5555 tools/theme.sh ../goldentvbox/theme     # apply
    TV_HOST=100.x.y.z:5555 tools/theme.sh --reset                 # back to the plain look

`app_keys` needs the launcher's key helper, which is switched on when the launcher is installed
with `HOME_KEY_SERVICE=1`; see cleanyourtv's documentation. On a box with 2 GB of memory,
`advanced_effects` is the first thing to set to `false` if the home screen feels slow.

## Help

1. **"What do you need help with?"** The person picks an app, or "Something else".
2. The box checks that Tailscale is up (and asks it to connect if not), then posts the request
   to `webhook_url`. When that succeeds it posts the same body to `webhook_url_diagnose`.
3. If the second post is accepted, the screen says **"Please don't touch the remote while I
   look."** A banner with the same message stays on top of whatever app the bot opens.
4. The bot answers by starting the app again:

       adb shell am start -n app.tvbox.support/.MainActivity --es result ok      --es code 1234
       adb shell am start -n app.tvbox.support/.MainActivity --es result contact --es code 1234

   `ok` shows "You are good to go!"; anything else shows "Contacting <contact_name>".
   `--es note "..."` replaces the second line. `code` is the request's `request_code`; an answer
   with another code is ignored.
5. No answer within `look_timeout_seconds`: the "Contacting" screen is shown. If the first post
   fails three times, the screen says to phone instead.

The request body:

    {"event_type": "help_requested", "device": "...", "app_label": "...", "app_package": "...",
     "request_code": "1234", "message": "...", "time": "...", "model": "...", "android": "...",
     "tailscale_ip": "...", "lan_ip": "...", "tailscale_was_up": true, "tailscale_up_now": true,
     "tailscale_connect_sent": false, "adb_enabled": true, "adb_guard": true,
     "uptime_minutes": 0, "free_storage_mb": 0}

**The app keeps ADB switched on.** With `WRITE_SECURE_SETTINGS` granted, `Access.java` turns
Developer options and debugging back on if they are switched off, and stops Android forgetting
approved computers after a week. It checks at start-up and every six hours. That is the point
of the app (nobody can help remotely once debugging is off), and it is only reasonable on a box
whose network you control. Leave the permission ungranted and the app changes nothing.

## Ask To Watch

| Listening | Matches from Jellyfin | Found in another app |
| --- | --- | --- |
| ![Listening](docs/5-ask-listening.png) | ![Results](docs/6-ask-results.png) | ![Found it](docs/7-ask-found.png) |

1. It listens as soon as it opens and shows "I heard: …".
2. It searches Jellyfin and shows the matches as posters. OK on one opens its page in the
   player app. A show listed in `episode_shows` opens on its episodes instead, the newest
   at the right end and already selected: OK plays it, and left goes back to earlier ones.
3. No match, or the person picks "look in my other apps": it posts the request to
   `webhook_url_ask` and waits up to `other_apps_timeout_seconds`. The bot opens the title in
   whichever app has it, and may say so first:

       adb shell am start -n app.tvbox.ask/.AskActivity --es result opening --es note "Found it on ..." --es code 1234
       adb shell am start -n app.tvbox.ask/.AskActivity --es result none --es code 1234

The request body:

    {"event_type": "ask_other_apps", "device": "...", "query": "...", "heard": "...",
     "request_code": "1234", "time": "...", "model": "..."}

The current request's code is also written to
`/sdcard/Android/data/app.tvbox.ask/files/request_code`, and emptied when the person asks for
something else or stops the search, so the bot can check it before opening anything.

### Choosing an episode

A daily show is awkward on a show's page: the person wants today's episode, or one they
missed, not a season list. Name such a show in `episode_shows` (in `config.xml`, the name as
Jellyfin has it) and asking for it opens on a row of its episodes instead.

| The newest is already selected | Left goes back to earlier ones |
| --- | --- |
| ![Episodes, newest selected](docs/8-ask-episodes.png) | ![Episodes, an earlier one selected](docs/9-ask-episodes-earlier.png) |

- The row runs oldest to newest, with the newest at the right end, selected and marked
  "Newest". OK plays it; an episode that was started carries on where it stopped.
- Only whole episodes are in view, and the row moves one episode at a time. Up to
  `episode_count` episodes are listed.
- The big line is the episode's name from Jellyfin, and the order is its air date there. When
  the name is not already the date, the air date is shown under it, with "Watched" or "Started".
- Playing uses `player_play_action` (Wholphin's playback intent by default). If the episodes
  cannot be fetched, the show's page opens as for any other show.
- Shows not in the list are unchanged. Adding one means a rebuild and install.

Test without speaking: `adb shell am start -n app.tvbox.ask/.AskActivity --es say "a title"`.
Log tag: `TvAsk` (Help: `TvSupport`).

**The microphone** is the remote's, through the box's standard speech recognizer. Google's
remote service switches it on only when listening starts straight after a key press on the
remote. Opening the app is such a press; when that is not enough, the screen asks for OK first.
The remote's own microphone button sends no key event and cannot be mapped to the app; map
another button to it in your launcher instead.

## The bot and the secrets

- [`hermes/`](hermes/README.md): the Hermes skill and the scripts it calls, as a starting
  point for your own bot, with how to set up the three webhook routes.
- [`docs/SECRETS.md`](docs/SECRETS.md): where each secret lives, how the bot uses a login
  without seeing it, what that does not protect against, and what to do if something leaks.

## Webhook signing

Requests are `POST`, JSON, with:

- `X-Webhook-Timestamp`: Unix seconds
- `X-Webhook-Signature-V2`: hex HMAC-SHA256 of `<timestamp>.<body>`, keyed with `webhook_secret`
- `X-Request-ID`: the same on every retry of one request, so the receiver can drop duplicates

Any 2xx answer counts as accepted. The URLs are plain HTTP on purpose: they are Tailscale
addresses, and Tailscale encrypts the traffic. Do not point them at a public address.

## Licence

[MIT](LICENSE). The theme in `theme/` is based on the glass theme from
[cleanyourtv](https://github.com/Gathin23/cleanyourtv), also MIT.
