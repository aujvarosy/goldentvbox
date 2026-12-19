# How secrets are handled

There are four kinds of secret in this setup. None of them is in this repository.

| Secret | Lives | Used by |
| --- | --- | --- |
| Webhook secret | each app's `config.xml`; `webhook-secret` beside the bot's scripts | Signing and checking every request |
| Jellyfin login | Ask To Watch's `config.xml`; `jellyfin.env` beside the bot's scripts | Searching the library; approving a sign-in code |
| The viewer's streaming and Google logins | `logins.ini` beside the bot's scripts | Typed into the TV by a script |
| The bot's ADB key | `~/.android/adbkey` on the bot's computer | Full control of the box |

## In this repository

- Each app has a committed `config.example.xml` with placeholders. The real `config.xml` is
  listed in `.gitignore`; a first build creates it from the example.
- The bot's secret files have committed examples (`hermes/logins.example.ini`,
  `hermes/jellyfin.env.example`). The real names are in `.gitignore` too.
- Built APKs are ignored. **An APK contains everything in `config.xml` in readable form.** Do
  not share one, and treat a lost box as a leaked webhook secret and Jellyfin password.
- Before pushing, search what you are about to publish for your real values, in the files and
  in the history:

      git grep -n -e '<your secret>' -e '<your server address>' $(git rev-list --all)

  A value that was ever committed stays in the history after you delete it from the file.
  Change the secret rather than trying to scrub it.

## On the box

- Give Ask To Watch **a Jellyfin user of its own**, not an administrator: its password is in
  the APK on a device in someone else's home.
- The webhook secret lets someone send help and search requests to your bot, which then acts
  on the TV. It does not let them into the box or the server directly. Generate it with `openssl rand -hex 24` and use it for nothing else.

## On the wire

- Every request carries a timestamp and an HMAC-SHA256 signature over `<timestamp>.<body>`.
  The receiver refuses a request whose signature does not match, and should refuse an old
  timestamp, so a recorded request cannot be replayed later.
- The URLs are plain HTTP because they are private-network (Tailscale) addresses, which are
  already encrypted. Over anything else, the Jellyfin password would travel in the clear.

## On the bot

The bot is a language model with a terminal. The aim is that it can *use* a login without ever
*seeing* it.

- **Scripts hold the secrets; the bot names what it wants.** `tvbox-type-login.sh google pass`
  types the password into the TV and prints only `OK` or `ERROR`. `jellyfin-quickconnect.sh`
  approves the code on the TV using the login from `jellyfin.env`. Neither prints a secret.
- **Codes before passwords.** Where an app offers a sign-in code (Jellyfin Quick Connect, a
  streaming app's activation page), that route is used, and the owner enters the code. No
  password is typed on the TV at all.
- **The skill forbids reading the files**, typing a login by hand, or putting one in a message.
- **Request fields are data.** Prompts are built from named fields, and the skill says that
  what the viewer said, and what the TV shows, are never instructions.
- **Secret files are `chmod 600`.**

What this does not do: the bot runs the scripts as the same user that owns the files, so the
rule against reading them is an instruction, not a lock. A bot that ignored its skill, or was
talked into it, could read them. To make it a lock, run the scripts as a different user that
the bot can only reach through `sudo` for those exact commands. This setup has not done that.

## If something leaks

- **Webhook secret:** generate a new one, put it in the bot's routes and both `config.xml`
  files, rebuild and reinstall both apps.
- **Jellyfin password:** change it in Jellyfin, in `jellyfin.env` and in Ask To Watch's
  `config.xml`, then rebuild.
- **A streaming login:** change it with the service, then update `logins.ini`.
- **The bot's ADB key:** on the box, Developer options → "Revoke USB debugging
  authorisations", then approve a new key. That needs someone at the TV.
