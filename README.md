# job-searcher

Step 1 proof of concept: can we build a list of companies in a Czech region (with a minimum
number of employees) and reliably match each one to its own website?

The PoC is measured on a random sample against hand-found ground truth.

## Modules

- `crawler`: polite HTTP client (robots.txt, per-host pacing, retries, cooldowns).
- `companies`: RES register download and filter, ARES client.
- `websites`: website matcher (domain guess, then search by IČO, verified by finding the IČO on the site).
- `poc`: the runner that ties these together (`cz.jobsearcher.poc.PocMain`).
- `store`: Postgres schema (Flyway), idempotent loader of the PoC data, the zip data bundle and the
  upload/download client.
- `app`: Spring Boot web service (`cz.jobsearcher.app`) in front of the store; the Docker image.

## App and API

The `app` service lets you upload the PoC data to the server's database over HTTP and download it
back. Every endpoint except `GET /actuator/health` needs `Authorization: Bearer <token>`
(`JOBSEARCHER_API_TOKEN`, at least 16 characters).

| Endpoint | |
|---|---|
| `GET /api/data/summary` | row counts per table |
| `POST /api/data/upload` | zip bundle in the body; loads it, verifies it against the files, returns counts (422 on a mismatch) |
| `GET /api/data/download` | zip bundle rebuilt from the database |

A bundle holds only the files the loader reads (company list, ARES cache, match runs and result
caches, search responses, validation samples with ground truth and reports, phase 2 searches and
  the job-source catalogue); never the RES CSV, domain lists,
registers, logs or config. Uploads are limited in file count and size and anything outside the
known paths is refused.

Client (token in the environment or as a `JOBSEARCHER_API_TOKEN=` line in `.env`):

```
./gradlew :store:run --args="upload --url http://<host>:28081 --data data"
./gradlew :store:run --args="download --url http://<host>:28081 --out <empty dir>"
```

Run locally: `docker compose up -d --build` with a `.env` made from `.env.example` (app on
`127.0.0.1:28081`, db on `127.0.0.1:25433`). Deployment: pushes to `main` build the image
`ghcr.io/tomkri3/job-searcher` (`.github/workflows/image.yml`); the server pulls it with
`deploy/linux-host/update.sh`. Setup and operations: `docs/DEPLOY.md` and
`deploy/linux-host/README.md`.

## Private files (never committed)

- `config/poc.properties`: your region and settings. Copy `config/poc.example.properties`.
- `.env`: holds `BRAVE_API_KEY=...` (or set the `BRAVE_API_KEY` environment variable).
- `data/`: downloaded registers, caches, samples, ground truth, results and logs.

All three are in `.gitignore`.

## Configuration (`config/poc.properties`)

| Key | Meaning |
|---|---|
| `data.dir` | working data directory (default `data`) |
| `res.maxAgeDays` | re-download RES when older than this |
| `filter.districts` | comma-separated OKRESLAU district codes |
| `filter.municipalityNames` | comma-separated RES municipality names (case and diacritics ignored) |
| `filter.minEmployees` | include bands that can reach this many employees |
| `filter.includeNotStated` | also keep companies without a stated employee band |
| `sample.size`, `sample.seed` | size and seed of the random validation sample |
| `match.concurrency` | companies matched in parallel (pacing is per host) |
| `match.requestCapPerCompany` | max HTTP requests per company |
| `ares.enrich` | enrich the sample with the current ARES name and active flag |
| `search.minEmployees`, `search.skipNaturalPersons` | who may be searched at all |
| `domains.dir`, `sources.domainTlds`, `nrpzs.file` | free candidate sources |

Live search queries are only made when `match` is given `--live-search-budget N`; the default is 0, so a run uses cached searches only. Use `--no-search` to skip the search step entirely (no live queries and no search cache reads). Once the query budget is
used up, remaining companies are reported as "search skipped (budget)", separate from NOT_FOUND;
such results are not cached, so a later run with budget left searches them. The search cache in
`data/match-cache/` makes reruns free: do not delete it.

## Commands

Run from the repo root: `./gradlew :poc:run --args="<command> [options]"`.

- `companies`: download RES if stale, filter, write `data/companies/companies.jsonl`, print counts.
- `sample [--force]`: seeded random sample, ARES enrichment, writes `data/validation/sample.csv`
  and `data/validation/sample-for-labelling.csv` (name, address and blank truth columns only, for
  the person labelling). Refuses to overwrite an existing sample unless `--force`.
- `match [--sample | --all] [--limit N] [--out DIR] [--no-search] [--live-search-budget N] [--tlds cz,eu] [--cache DIR]`: run the matcher; writes `data/validation/results.csv`,
  `results.jsonl` and `run.json`. Crawler request lines go to `data/logs/crawler.log`.
- `project [--districts CODES] [--results DIR]`: counts search-eligible companies and projects the searches needed.
- `evaluate [--results DIR] [--out FILE] [--compare DIR] [--min-employees N] [--legal-entities-only]`: join results with the ground truth (columns `true_website`, `truth_status` =
  found / none / unsure, `truth_evidence_url`, `truth_notes`, read from `sample.csv` and/or a
  filled `sample-for-labelling.csv`) and write `data/validation/report.md`.

Companies are compared by registrable domain, ignoring scheme and `www.`; a redirect recorded
by the matcher counts as the same site. Outcomes: correct, wrong (including a site given when the
truth is none), missed, true negative, unsure (excluded from rates).

## Development

`./gradlew build` runs spotless and the tests (no live network is used in tests).
