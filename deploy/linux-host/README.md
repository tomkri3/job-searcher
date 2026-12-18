# Running the stack on a Linux host (any Linux VM or server with Docker)

The repo is cloned on the host; `deploy/linux-host/compose.override.yaml` is layered over the root
`docker-compose.yml`, so there is one source of truth. It replaces the app's local build with the
prebuilt image `ghcr.io/tomkri3/job-searcher` (built by `.github/workflows/image.yml`), and the
named volume `pgdata` and `./backups` with bind mounts in the data directory. This is a separate
compose project (`job-searcher`) that can run next to property-tracker on the same host: it uses
only host ports 25433 (db, 127.0.0.1) and 28081 (app) (property-tracker: 25432, 28080, 23000) and
its own volumes and containers.

Needs Docker Engine 25+ with Compose 2.24+ (`!reset` in the override). The user running it must be
in the `docker` group (else prefix `docker` with `sudo`). Layout:
```
~/job-searcher/
  repo/      git clone (compose file, db/init, backup, deploy)
  .env       secrets, NOT in git, one level above the clone, linked into repo/
  pgdata/    Postgres data (bind mount, uid 999)
  backups/   daily pg_dump files (written by the backup service as root)
```
If `~/job-searcher` is on a dataset (e.g. TrueNAS), see `JOBSEARCHER_DATA_DIR` and add the dataset
to a periodic snapshot task.

## Memory
Measured at rest after the data upload: app about 210-250 MiB (`mem_limit` 768m, JVM heap at most
75 % of it), db about 50 MiB (`mem_limit` 768m, Postgres defaults), backup 2 MiB (`mem_limit`
128m). During an upload of the Step 1 data (about 5 MB of files) and the downloads the app stayed under 250 MiB. So
the stack needs about 0.3 GiB in use, with room for 1.6 GiB of limits, on top of property-tracker.
Step 2 (Chromium for crawling) will need its own budget and a separate memory limit.

## 1. Clone and configure
```
mkdir -p ~/job-searcher/pgdata ~/job-searcher/backups && cd ~/job-searcher
git clone https://github.com/tomkri3/job-searcher.git repo
cp repo/.env.example .env && chmod 600 .env
```
No `chown` is needed for an empty `pgdata`: the postgres entrypoint takes ownership on first start.
Only if it fails with a permission error, run `sudo chown 999:999 pgdata && sudo chmod 700 pgdata`
(postgres in the container is uid 999).
Edit `.env` (secrets: `python3 -c "import secrets; print(secrets.token_urlsafe(32))"`, at least 16
characters, none reused; the five of them are the four database passwords and
`JOBSEARCHER_API_TOKEN`). Changes against the defaults:
```
BIND_ADDRESS=<LAN or VPN address of this host>    # the app port; NEVER a public address (see below)
DB_BIND_ADDRESS=127.0.0.1                         # keep: Postgres stays local (SSH tunnel)
JOBSEARCHER_DATA_DIR=/home/<user>/job-searcher    # absolute path (default ".." = above the clone)
COMPOSE_FILE=docker-compose.yml:deploy/linux-host/compose.override.yaml
```
`COMPOSE_FILE` makes plain `docker compose` always include the override (without it, `up` would
create a named volume instead of using the bind-mounted `pgdata`, and build the image locally).
Link the file into the clone so Compose picks it up: `ln -s ../.env ~/job-searcher/repo/.env`
(`repo/.env` is git-ignored).

`BIND_ADDRESS`: the app speaks plain HTTP with one bearer token. Bind it to the host's LAN or VPN
address (or leave 127.0.0.1 and use `ssh -N -L 28081:127.0.0.1:28081 <user>@<host>`); never to
0.0.0.0 on a host that is reachable from the internet, and never forward the port on the router.

The image is pulled from GHCR without a login only when the package is public: in the GitHub
repo, Packages > job-searcher > Package settings > Change visibility > Public (once, after the
first image build; the repo itself is public but a new package starts private). Otherwise
`docker login ghcr.io` on the host with a personal access token that has `read:packages`.

## 2. First start
```
cd ~/job-searcher/repo
docker compose pull
docker compose up -d       # always all services (db, backup and app)
docker compose ps          # db, backup and app must become healthy
```
The first start of an empty `pgdata` creates the roles `jobsearcher_app`, `jobsearcher_ro` and
`jobsearcher_backup` (`db/init/roles.bash`). Run `docker compose logs db | grep roles:` to see
"tables/views not owned by jobsearcher_app: 0". The app connects as `jobsearcher_app` and runs the
Flyway migrations at startup, so there is nothing to migrate by hand.

Check from the PC: `curl http://<host>:28081/actuator/health` (open) and
`curl -H "Authorization: Bearer <token>" http://<host>:28081/api/data/summary`.

## 3. Upload the data from the PC
In the job-searcher checkout on the PC put the token in the environment, or as a
`JOBSEARCHER_API_TOKEN=<token>` line in its `.env` (git-ignored; never on the command line), then:
```
./gradlew :store:run --args="upload --url http://<host>:28081 --data data"
```
This zips only the files the exporter reads (not the RES CSV, domain lists, registers, logs or
config), uploads them, and the server loads every table (idempotent upserts, safe to repeat) and
verifies: row counts against the files, and every search-cache file against `search_response`
(equal JSON content). The client prints the counts and `verify OK`; on a mismatch it lists them
and exits 1 (the server answers 422). Get the data back with
`./gradlew :store:run --args="download --url http://<host>:28081 --out <empty dir>"`.
Downloaded files hold the same data but are not byte-identical: the server re-serialises them
(for example `results.jsonl` rows), so compare them parsed, not with a byte diff.

The direct loader through an SSH tunnel to the db (`ExportMain --jdbc-url ...`, password in
`JOBSEARCHER_DB_PASSWORD`) still works for debugging: `ssh -N -L 25433:127.0.0.1:25433
<user>@<host>`.

## 4. Backups and restore
The `backup` service writes `jobsearcher-<ts>.dump` into `backups/` every day (07:30, 14 days kept).
Dump on demand:
```
docker compose exec backup bash /backup/backup.sh --once
```
Plain SQL alternative, as the superuser:
`docker compose exec -T db sh -c 'pg_dump -U "$POSTGRES_USER" -Fc "$POSTGRES_DB"' > jobsearcher.dump`

Restore (superuser; the stack running, into an empty database):
```
docker compose exec db sh -c 'dropdb -U "$POSTGRES_USER" --if-exists "$POSTGRES_DB" && createdb -U "$POSTGRES_USER" -T template0 "$POSTGRES_DB"'
docker compose exec -T db sh -c 'pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --exit-on-error' < ~/job-searcher/backups/jobsearcher-<ts>.dump
docker compose exec db bash /jobsearcher-db/migrate-roles.sh     # must end "not owned by jobsearcher_app: 0"
```
(If the dump files are root-only, use `sudo cat file |` instead of `<`.) The dumps sit on the same
disk as `pgdata`: the dataset must also be in a snapshot task, and a copy should leave the server.

## 5. Updating
Merge to `main`: the `image` workflow builds and pushes the image to GHCR (tags `latest` and
`sha-<short>`; only when app, store, companies, jobs, Gradle files or the Dockerfile changed). Then on
the host: `ssh <user>@<host>`, `cd ~/job-searcher/repo && bash deploy/linux-host/update.sh`:
`git pull --ff-only`, `docker compose pull`, `up -d` (the app migrates the database at startup),
prune of old images, status. Roll back by setting `JOBSEARCHER_IMAGE_TAG=sha-<short>` in `.env` and
running `update.sh` again.
