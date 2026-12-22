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

## Export activities by name to CSV (Personal API)
Find one or more activities by title over a date range and write their metrics (time, distance, pace, HR,
calories, elevation) to a CSV file. Run `help activities` in the shell for the full reference.
```
garmin> activities name="Morning Run" back=7d                          # last 7 days -> activities.csv
garmin> activities name="Morning Run" name=Parkrun back=3m out=runs.csv # several titles, last 3 months
garmin> activities name="Morning Run,Lunch Ride" from=2026-10-01 to=2026-12-01 out=q4.csv
garmin> activities name=park match=contains back=1y                    # substring match
```
One-shot: `./gradlew run --console=plain --args='activities name="Morning Run" back=3m out=runs.csv'`

- `name=` title(s), comma-separated or repeated (required); matching is case-insensitive, whole title unless `match=contains`.
- `back=` `7d` days, `2w` weeks, `3m` months, `1y` years (default `30d`); or `from=`/`to=` as `yyyy-MM-dd` (not both).
- `out=` CSV base name (default `activities.csv`); a timestamp is added every run (e.g. `activities-20261222-101500.csv`) so files are never overwritten. Files are saved in `~/.garmin-cli/exports/` (outside the repo, so never committed) unless `out=` is an absolute path.
- Columns: the Garmin website export columns (Activity Type, Date, Favorite, Title, Distance, Calories, Time, Avg HR ...
  Max Elevation), then `Activity ID`, `Duration (s)` and every other field Garmin returns as `raw.<field>`; oldest first.
  Fields the API doesn't supply are blank.
- Matching ignores case and leading/trailing whitespace in both the titles you type and the Garmin titles.
- Logging is brief by default (search range and names, then the number of records saved and the file path). Add `verbose` (or `-v`) to also log every page request, HTTP status and each activity checked and the titles seen: `activities name="Morning Run" back=3m verbose`.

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
