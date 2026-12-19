# Notes for coding agents

**Golden Box TV**: a help button and voice search for your technically challenged friends and
family, running on your own infrastructure. Two independent Android TV apps, each its own Gradle project. Read `README.md` first: it
describes what the apps do and the webhook contract a bot must follow.

- `support-app/` — **Help** (`app.tvbox.support`): sends a help request, shows a "don't touch
  the remote" banner, keeps ADB switched on.
- `ask-app/` — **Ask To Watch** (`app.tvbox.ask`): voice search of Jellyfin, with a webhook
  fallback for titles Jellyfin does not have.

## Helping someone get started

If you were pointed at this repository and asked to set it up, follow `README.md` in order:
"Before you start: ADB stays on" (make sure the person accepts it), "First step: cleanyourtv",
"Settings", "Build and install", then "Home screen theme". Ask for the values you cannot know:
the server's address, the Jellyfin login, the webhook secret, the contact's name. Check each
step worked before the next, and ask before installing anything on the TV.

## Where this fits

This repository is step two. Step one is [cleanyourtv](https://github.com/Gathin23/cleanyourtv),
a separate project that removes the stock home screen and installs its own launcher
(`com.gathin.tvhome`). It is not vendored here and must not be copied in; expect it cloned
beside this folder. Launcher bugs and features belong there, not here.

`theme/config.json` is the one piece that joins the two: a cleanyourtv theme (its "glass" theme
with our `dock_apps`, `app_keys` and `greeting_name`) that puts Ask To Watch in the dock and on
the remote's Netflix button. It is applied with cleanyourtv's `tools/theme.sh`, not by anything
in this repository. If an app's package name changes, change it there too. Its keys are defined
by the launcher; do not invent new ones. The wallpaper is cleanyourtv's file and is ignored by
git here.

The setup needs ADB debugging left on permanently on the box; it is how the bot gets in. That
is a deliberate trade-off, stated at the top of `README.md`. Do not "fix" it, and do not
suggest exposing port 5555 beyond a private network.

## Secrets

- `*/app/src/main/res/values/config.xml` holds real server addresses, a Jellyfin login and the
  webhook secret. Git ignores it. Never commit it, print its values, or copy them into another
  file.
- A new setting goes in **both** `config.example.xml` (placeholder value, committed) and the
  local `config.xml`, and in the settings table in `README.md`.
- Built APKs contain those values. Do not commit or upload them.
- `build.local.env` is per-computer and ignored. Leave it alone.
- `hermes/` is the bot side: a skill and scripts, published as a template. Its real secret
  files (`webhook-secret`, `logins.ini`, `jellyfin.env`) are ignored; only the `.example` files
  are committed. Scripts there must never print a secret: `OK` or `ERROR` lines only.
- `docs/SECRETS.md` explains the whole scheme. Keep it true when you change how a secret is
  stored or used.

## Build

    SKIP_INSTALL=1 ./build-and-install.sh ask-app        # build only
    ./build-and-install.sh support-app [adb serial]      # build and install on the box

Building needs Docker. There are no tests and no linter set up; a successful build is the check.
Installing changes a real TV in someone's home: do it only when asked.

The debug signing key lives in the Docker Gradle volume. Do not delete that volume or change
`IMAGE` / `GRADLE_VOLUME`: a build signed with another key cannot be installed over the app
already on the box.

## Code conventions

- Plain Java 17, Android SDK only. No libraries, no AndroidX, no Kotlin, no layout XML: screens
  are built in code. Keep it that way unless asked.
- `minSdk 26`, `targetSdk 34`. Raise `versionCode` in `app/build.gradle` when behaviour changes.
- On-screen text is for a non-technical person: short, plain sentences, large type, no jargon
  or error codes. Every screen must be usable with a remote's D-pad, OK and Back only.
- Network calls block; run them off the main thread, as the existing code does.
- Log tags: `TvSupport` and `TvAsk`.

The only bot these apps have been tested with is Hermes (its "generic V2" webhook). Do not
claim another receiver works without trying it.

## Do not break

- **The webhook contract** (headers, signing, JSON fields) and **the answer intents**
  (`am start ... --es result ... --es code ...`). Bots outside this repo depend on them. Adding
  a JSON field is fine; renaming or removing one is not. The Help app treats any `result` other
  than `ok` as "contacting".
- **`request_code` handling**: an answer with a stale code must be ignored, so an old bot run
  cannot act on a newer request.
- **`Access.java`**: it keeps remote access to the box alive. A change that lets debugging stay
  off can leave the box unreachable without a visit.

## Testing on a box

    adb shell am start -n app.tvbox.ask/.AskActivity --es say "a title"     # skips the microphone
    adb shell am start -n app.tvbox.support/.MainActivity --es result ok    # shows the green screen
    adb logcat -s TvAsk TvSupport

Started from ADB there is no key press on the remote, so the microphone stays off; that is
expected, not a bug.
