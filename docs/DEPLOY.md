# Deploying the job searcher

The stack is `docker-compose.yml`: PostGIS Postgres (`db`), a daily `pg_dump` (`backup`) and the
web service (`app`: upload and download of the PoC data bundle over HTTP, the Step 2 backend
later). It mirrors the property-tracker stack and runs as a separate compose project on the same
server. Server steps: `deploy/linux-host/README.md`.

## 1. Compose project and ports
- Project name `job-searcher` (volume `job-searcher_pgdata`). A checkout that is not the live
  stack sets `COMPOSE_PROJECT_NAME` and another `DB_HOST_PORT` in its `.env`, so it can never
  recreate the live containers.
- Host port 25433 (`DB_HOST_PORT`) on `DB_BIND_ADDRESS` (127.0.0.1); the app on `APP_HOST_PORT` 28081 on
  `BIND_ADDRESS`. property-tracker on the same
  host uses 25432, 28080 and 23000. Never expose Postgres to the LAN or the internet: use
  `ssh -N -L 25433:127.0.0.1:25433 <user>@<host>`.

## 2. Secrets
`.env` is git-ignored; start from `.env.example`. Four passwords (superuser, app, read-only,
backup): at least 16 characters, not `change-me`, none reused. They are applied when the data
directory is first created, and again by `docker compose exec db bash /jobsearcher-db/migrate-roles.sh`
after a change.

## 3. Database roles (`db/init/roles.bash`)
| Role | Use |
|---|---|
| `jobsearcher` (POSTGRES_USER) | superuser: init and admin work only |
| `jobsearcher_app` | owns every object; the exporter (`store` module) and Flyway connect as it |
| `jobsearcher_ro` | read-only (SELECT, also on future tables) for queries and BI tools |
| `jobsearcher_backup` | read-only, `pg_read_all_data`, for `pg_dump` |

## 4. The app and loading data
`app` (image `ghcr.io/tomkri3/job-searcher`, built from the root `Dockerfile`) connects as
`jobsearcher_app` and runs the Flyway migrations of `store/src/main/resources/db/migration` at
startup. Every endpoint except `GET /actuator/health` needs `Authorization: Bearer
<JOBSEARCHER_API_TOKEN>` (16+ characters, else the app refuses to start). Plain HTTP: bind it to a
LAN or VPN address (`BIND_ADDRESS`) or use an SSH tunnel, never a public interface.

| Endpoint | |
|---|---|
| `GET /api/data/summary` | row counts per table |
| `POST /api/data/upload` | body: the zip bundle; loads it (idempotent upserts), verifies, returns counts; 422 when the verification finds a mismatch, 400 for a refused bundle, 413 over a limit |
| `GET /api/data/download` | a zip bundle rebuilt from the database |

The bundle holds only the files the exporter reads: `companies/companies.jsonl`,
`ares-cache/*.{json,404}`, `validation/{results.jsonl,run.json,sample.csv,truth-*.csv,report-*.md}`,
`validation/<label>/{results.jsonl,run.json}`, `match-cache*/results/*.json` and
`match-cache*/search/<provider>/*.json`. Further validation samples live in `validation/<set>/`
(`sample.csv`, `truth-*.csv`, `report-*.md`, runs in `validation/<set>/<run>/`; they are stored with
`sample_set = <set>` and run/report labels `<set>/<run>`, apart from the original sample), the
phase 2 files in `phase2/aggregator-search/<n>.json` (raw search responses, stored in
`search_response` under cache set `phase2-aggregator-search`) and the job-source catalogue
`phase2/job-sources.csv` (table `job_source`, all text columns). Anything else, absolute paths, `..` and duplicates are
refused. Limits: 100 000 files, 256 MB per file and 512 MB in total uncompressed, 256 MB request
(`jobsearcher.upload.*` in `app/src/main/resources/application.yml`); one upload at a time; the
bundle is extracted to a temp dir that is deleted afterwards.

Client, from the PC checkout (token in env `JOBSEARCHER_API_TOKEN` or in its `.env`):
`./gradlew :store:run --args="upload --url http://<host>:28081 --data data"` and
`./gradlew :store:run --args="download --url http://<host>:28081 --out <empty dir>"`.
The direct loader (`ExportMain --jdbc-url ...` over an SSH tunnel to the db) still works.

### Web UI (job seeker)
Server-rendered Czech pages on the same port: `/` (offers), `/ulozene`, `/odpovezeno`, `/skryte`,
`/nabidka/<id>`, `/admin` (crawl runs, counts by tier; not linked from the menu) and `/prihlaseni`
(login). They use a password login, not the bearer token (which does not open them), and
the API paths stay bearer-only. Settings, all environment variables in `.env`:

| Variable | |
|---|---|
| `JOBSEARCHER_UI_PASSWORD` | the login password, at least 12 characters, generate it yourself. Unset or shorter: every UI path answers 503 and the API keeps working |
| `JOBSEARCHER_UI_COOKIE_SECURE` | `true` only behind HTTPS (Secure flag on the cookies); default `false` for plain LAN http |
| `JOBSEARCHER_UI_LANGUAGE_NAME` | the preferred language as shown in reason lines and table rows (generic default) |
| `JOBSEARCHER_UI_LANGUAGE_GROUP_LABEL` | heading of the group of offers that mention it (generic default) |
| `JOBSEARCHER_UI_APPLY_URL_TEMPLATE` | URL of an ad on the Úřad práce portal, `{id}` = the ad's source id (default in `application.yml`) |

Sessions are `HttpOnly`, `SameSite=Strict`; after 5 failed logins from one address logins are
refused for a minute; a POST whose `Origin`/`Referer` host differs from the request host is
rejected. The pages read the `job_list` view (Flyway V4); the rows come from the loader
(`jobs` module, `ModelValidationMain`), whose private `config/poc.properties` holds the scorer's
word lists (`score.*`) and the municipality names (`area.municipalityCodeNames`).

### Nightly import
The app keeps the job tables current by itself: every night it downloads the MPSV open-data file
(about 182 MB, one request, conditional), loads the ads with a workplace in the area, looks up
unknown employers in ARES and runs the scorer. Nothing is done unless it is switched on.

1. **Private file.** The area list comes from the database (`company` rows with `origin =
   'area_list'`, from the uploaded bundle). The rest is private configuration, the same keys as
   `config/poc.example.properties`: `area.municipalityCodes`, `area.municipalityCodeNames`,
   `score.*` and the language rule. Put the file on the server, outside the clone, mode 600, owned
   by the uid of the container user (10001): `sudo install -m 600 -o 10001 -g 10001 private.properties
   /home/<user>/job-searcher/private.properties`.
2. **`.env`:** `JOBSEARCHER_IMPORT_ENABLED=true` and `JOBSEARCHER_PRIVATE_CONFIG_FILE=<that absolute
   path>`; optionally `JOBSEARCHER_IMPORT_CRON` (default `0 30 4 * * *`, Europe/Prague). Compose
   mounts the file read-only at `/config/private.properties` and passes the path to the app as
   `JOBSEARCHER_PRIVATE_CONFIG`. Without the file the app starts and the import logs
   `JOBSEARCHER_PRIVATE_CONFIG is not set: the import refuses to run`. Then
   `docker compose up -d`.
3. **First run by hand:** log in, open `/admin`, press "Spustit import teď" (the same code path as
   the schedule, in the background; the result is a new row in the runs table). Do it once before
   relying on the night run. The data upload of section 4 must have happened first (it provides
   the area list).

What a run costs. The first run (no stored ETag) downloads the whole file once (182 MB, streamed
to a temp file in the container and deleted afterwards; 1 GB cap), loads the area ads and looks up
at most 300 unknown employers in ARES, one per second (about 5 minutes); the rest of the unknown
employers wait for the next nights, their ads are loaded at once with a placeholder employer that a
later run fills in. A night with no new file costs one request that gets `304 Not Modified`:
nothing is loaded or scored, and the runs table shows it as "Beze změny (304)". A 5xx or I/O error
is retried once after two minutes; a run never makes more than two requests to MPSV. A change of
the private file does not trigger a reload by itself (a 304 skips the load); it applies at the next
changed file.

Only one run can be active (a Postgres advisory lock), so a manual and a scheduled run never
overlap. A run killed with the container is closed as failed by the next run. The `/admin` table
shows for each run: trigger, status, unchanged (304), HTTP requests (of any source), seen, new, changed, closed,
ARES lookups and errors, and the error text.

### Job boards
Besides the MPSV file the nightly run can read job boards (jenprace.cz, easy-prace.cz,
dobraprace.cz). Nothing is read unless the private file says so: a deploy without these keys
behaves exactly as before. Keys (see `config/poc.example.properties`):

- `boards.enabled`: comma list of source codes (`jenprace`, `easyprace`, `dobraprace`); empty or
  missing means none.
- `boards.<code>.listingUrls`: comma-separated listing URLs, each containing `{page}`. They name the
  area, so they live only in the private file.
- `boards.<code>.maxListingPages` (30), `maxDetails` (300), `maxRequests` (400): per-run limits;
  `minIntervalMs`: pause between requests to the board (jenprace 1000, easyprace 1500, dobraprace
  5000).

Each enabled board runs after the MPSV step in its own `crawl_run` row (`/admin`: source, requests,
seen/new/closed); a failing board is recorded and the next one still runs. The scorer runs once at
the end. robots.txt is obeyed, the User-Agent is the generic default, and a 403/429, a challenge
page or a used-up request budget ends that board's run early (the sweep is then not complete). An
ad is closed when its page answers 404/410, or when it is missing from two complete sweeps in a
row. An employer is matched to the MPSV data by the IČO the ad shows, else by its unique name;
jobs without a known IČO are merged by employer name, title and town.

## 5. Backups
Daily `jobsearcher-<ts>.dump` (custom format) into `backups/`, 14 days kept, healthcheck unhealthy
when the newest dump is older than 26 h. Dump now: `docker compose exec backup bash /backup/backup.sh --once`.
Restore: see `deploy/linux-host/README.md` section 4. Also snapshot the dataset that holds
`pgdata` and `backups`, and copy dumps off the server.

## 6. The Postgres image
`postgis/postgis:17-3.5`, the same as property-tracker (Step 2 needs geo queries). A major version
upgrade needs a dump and restore into a new data directory; do not just change the tag.

## 7. The image and CI
`.github/workflows/image.yml` builds the root `Dockerfile` on every push to `main` that touches
`app/`, `store/`, `companies/`, the Gradle files, the Dockerfile, `.dockerignore` or the workflow,
and pushes `ghcr.io/tomkri3/job-searcher:latest` and `:sha-<short>` (linux/amd64, only the automatic
`GITHUB_TOKEN`). Make the package public once (Packages > job-searcher > Package settings), or
`docker login ghcr.io` on the host. Memory limits: app 768m, db 768m, backup 128m. The image also builds the `jobs` module (the nightly import).
