# shield-worker

Cloudflare Worker for the MuleHunter Shield Android app. It does two jobs:
- **Email alerts.** Sent from `alerts@example.com` only, and only to an address the user verified with a one-time code.
- **"In simple words" explanations** (`POST /v1/explain`). It forwards an anonymised alert to the laptop backend's local-model route (`BACKEND_URL` + `/api/v1/shield/explain`, opened by `SHIELD_BACKEND_TOKEN`) and returns the checked answer.

API, abuse controls and the demo are in `../docs/SHIELD_APP.md`.

```bash
cd ../web
npx wrangler deploy --cwd ../shield-worker            # deploy
npx wrangler secret put SIGNING_KEY --cwd ../shield-worker   # HMAC key, 32+ random chars (rotating it signs everyone out)
npx wrangler secret put APP_KEY --cwd ../shield-worker       # must match appKey in the app's shield.properties
npx wrangler secret put SHIELD_BACKEND_TOKEN --cwd ../shield-worker   # must match MULEHUNTER_SHIELD_TOKEN in backend/.env
npx wrangler dev --cwd ../shield-worker --port 8799   # local run: emails are written to .wrangler/tmp/email, not sent
```

For local runs, put these in `.dev.vars` (git-ignored):
- dummy `SIGNING_KEY` and `APP_KEY` values;
- `BACKEND_URL=http://127.0.0.1:8080` (or a test backend);
- `SHIELD_BACKEND_TOKEN`, set to that backend's `MULEHUNTER_SHIELD_TOKEN`.

Explain limits: 6 per minute per network (`LIMIT_EXPLAIN`) and 300 per day in total (KV counter). The Worker returns 503 when the backend or the model is down, and 422 when the model's answer fails the backend's checks.
