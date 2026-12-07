# salOS Cloud

Remote control of a salOS TV from Samsung SmartThings, without a SmartThings Hub.

```
SmartThings app -> SmartThings cloud --(OAuth + Schema webhook)--> Cloudflare Worker
                                                                       |  Durable Object "TVConnection" (SQLite)
salOS TV (Android 9, armeabi-v7a) <------ WSS (device token) ----------+
```

## Worker (`cloud/worker`)
- Routes: `/health`, `/connection/health`, `/tv/connect` (WSS), `/tv/status`, `/tv/pair/start`, `/tv/pair/status`, `/pair`,
  `/oauth/authorize`, `/oauth/token`, `/smartthings`.
- One Durable Object (`TV_CONNECTION`, id `main`) holds all state. Class name and binding are unchanged, so existing data is kept.
- Secrets (Cloudflare, never in Git): `TV_SECRET`, `OAUTH_CLIENT_SECRET`, `OWNER_PASSWORD`, and new `ST_CALLBACK_CLIENT_SECRET`
  (the SmartThings Schema client secret from Samsung Developer Center, used for state callbacks).
- Tests: `cd cloud/worker && npm install && npm test` (Miniflare with real Durable Object SQLite).
- Deploy: `npx wrangler deploy` with `CLOUDFLARE_API_TOKEN`, or the GitHub Action (main branch, environment `production`).
- Rotate a secret: `npx wrangler secret put OAUTH_CLIENT_SECRET` and paste the same value into Samsung Developer Center.

## Linking steps
1. TV: Settings > salOS Cloud > Pair this TV. A code appears.
2. Phone: open `<worker>/pair`, enter the code and the owner password.
3. SmartThings (Developer Mode): add the salOS schema device, sign in with the owner password on the salOS page, press Authorize.

## What the TV can do
Real: power on (wake), volume, mute, HDMI input, media keys (play/pause/stop/ff/rewind/next/previous), on-screen notification, state sync.
Needs root/system rights (reported as unsupported otherwise): remote keys (keypadInput), power off (also needs the owner switch in settings).
Not offered on this build: tvChannel, audioNotification, mediaPlaybackRepeat, mediaPlaybackShuffle.
A fully powered-off TV cannot be woken from the cloud unless the hardware supports wake over network.

## CI
`cloud/ci/salos-cloud-worker.yml` is the GitHub Actions workflow (tests on every change; deploy from main with the `production` environment and secrets `CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_ACCOUNT_ID`). Copy it to `.github/workflows/` to enable it: the push token used so far has no `workflow` scope, so it could not be added from here.
