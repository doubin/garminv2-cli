# Garmin API CLI (v2, Gradle)

Interactive terminal client for the **Garmin Connect Developer Program** APIs (Health, Activity, Backfill,
Training, Courses, Women's Health, User). Pure JDK 17+, no dependencies.

```bash
./gradlew run --console=plain   # compile + start the interactive shell
./gradlew run --console=plain --args="endpoints"   # one-shot
```

## Personal API Key (individual use)
If you created a key at https://connect.garmin.com/app/settings/personalApiToken:
```
garmin> setup            # mode: personal, then paste the key
garmin> auth login       # swaps the key for a 24h bearer token (auto-renews)
garmin> endpoints        # 26 Personal API endpoints
garmin> call sleep-summaries from=2026-12-01 to=2026-12-07
garmin> call activity-download activity_id=123 out=act.zip
```
Pull-only; no webhooks. Endpoint paths come from Garmin's `connect-personal-api-python` client.

## Prerequisites (partner/OAuth apps)
1. Approved Garmin developer account + an app at https://developerportal.garmin.com (consumer key/secret).
2. Register a redirect/callback URI (OAuth 2) and, for push data, an HTTPS webhook URL.

## Quick start
```
garmin> setup                       # key, secret, oauth1|oauth2, redirect URI
garmin> auth login                  # open the printed URL, paste back the code / verifier
garmin*> endpoints
garmin*> call dailies from=24h
garmin*> call workout-create body=@workout.json
garmin*> raw GET /wellness-api/rest/user/id
garmin*> webhook start 8080         # receive pushes (expose via ngrok/cloudflared)
```
Settings and tokens live in `~/.garmin-cli/config.properties` (chmod 600).
`GARMIN_CLIENT_ID` / `GARMIN_CLIENT_SECRET` env vars override stored values.

## Notes
- Health/Activity pulls use *upload time* windows of at most 24 h; Backfill takes up to 90 days and answers
  `202` — the data arrives asynchronously at your webhook.
- Endpoints flagged `[path unverified]` (Training, Courses, Women's Health) were written from memory;
  Garmin's specs are behind the developer-portal login. Check them there, and use `raw` for anything that differs.
  All auth URLs and the API base are overridable via `config set` (e.g. `oauth2.token.url`, `api.base`).
- `GARMIN_DEBUG=1` prints stack traces.
