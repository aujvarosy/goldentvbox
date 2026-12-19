# The bot side: Hermes

The two apps only send requests. Something has to receive them, look at the box and answer.
This folder is what that looks like with [Hermes](https://github.com/NousResearch/hermes-agent):
a skill and the scripts it calls. It is a starting point taken from one working setup, with the
household's own details removed. Expect to edit it.

| File | What it is |
| --- | --- |
| `skill/tvbox-support/SKILL.md` | The skill: what the bot may do, must ask about, and must never do. Fill in "Your setup". |
| `scripts/tvbox-ask-open.sh` | Opens a title in a streaming app for an Ask To Watch request, or tells the TV it was not found. Refuses a request that is no longer current. |
| `scripts/tvbox-type-login.sh` | Types a saved username or password into the TV without printing it. |
| `scripts/jellyfin-quickconnect.sh` | Approves the Quick Connect code shown on the TV, so no password is typed there. |
| `scripts/send-test.sh` | Sends a correctly signed test request, to test the route without the TV. |
| `logins.example.ini`, `jellyfin.env.example` | The shape of the secret files. The real ones are never committed. |

The scripts were changed for publication (addresses and names removed, `TV_HOST` made
required) and only checked for syntax afterwards, not run against a TV again.

## Setting it up

1. **Copy** `scripts/` to the bot's script folder (the skill assumes `/opt/data/scripts/tvbox/`)
   and install the skill. Set `TV_HOST=100.x.y.z:5555` in the bot's environment.
2. **Create the secret files** beside the scripts, each `chmod 600`:
   - `webhook-secret`: `openssl rand -hex 24 > webhook-secret`. The same value goes in both
     apps' `config.xml` as `webhook_secret`.
   - `jellyfin.env`, from `jellyfin.env.example`.
   - `logins.ini`, from `logins.example.ini`, only if you want the bot to type logins.
3. **Create three webhook routes**, all with that secret and the "generic V2" signature
   (`X-Webhook-Signature-V2` and `X-Webhook-Timestamp`: hex HMAC-SHA256 of `<timestamp>.<body>`):

   | Route | Agent | Does |
   | --- | --- | --- |
   | `tvbox-help` | none | Forwards an instant notice to you. Its success is what the TV waits for first. |
   | `tvbox-diagnose` | yes, with the skill | Looks at the box and answers the TV. Needs a terminal (for `adb`), file access and vision. |
   | `tvbox-ask` | yes, with the skill | Finds a title in the other apps. Needs the same, plus web search. |

   Build each route's prompt from named fields of the request (`{device}`, `{app_label}`,
   `{app_package}`, `{request_code}`, `{query}`), not the raw body, so nothing in a request can
   steer the bot. In the setup this came from, the agent routes needed their toolsets set by
   hand; check your Hermes version's documentation for how.
4. **Make the webhook port reachable** from the box over your private network, and only there.
5. **Give the bot `adb`** and approve its key on the box: the first `adb connect` shows "Allow
   USB debugging?" on the TV. Tick "Always allow" while you are still in the same room as the box.
6. **Test** without the TV: `scripts/send-test.sh http://<bot>:8644/webhooks/tvbox-help`. Expect
   HTTP 200 and a notice that says it is a test. Change one character of the secret in a copy
   and expect it to be refused. Then press the real Help tile.

How the secrets are kept apart from the bot is described in [`docs/SECRETS.md`](../docs/SECRETS.md).
