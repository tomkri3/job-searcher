#!/bin/bash
# Database roles of the stack. Idempotent: creates what is missing, fixes what is not, and can run
# any number of times, also while clients are connected.
#   fresh install:    db/init/01-init.sh runs it on the first start of an empty pgdata directory
#   existing install: db/migrate-roles.sh runs it (docker compose exec db bash /jobsearcher-db/migrate-roles.sh)
# The entrypoint ignores this file (it runs only *.sh and *.sql files of docker-entrypoint-initdb.d).
#
# Roles (none is a superuser; POSTGRES_USER stays the superuser, for init and admin work only):
#   jobsearcher_app     owns every object in schema public (tables, sequences, views, functions,
#                       types, flyway_schema_history); the exporter and Flyway connect as it
#   jobsearcher_ro      read-only (default_transaction_read_only); SELECT on all tables and views,
#                       also future ones (default privileges FOR ROLE jobsearcher_app)
#   jobsearcher_backup  read-only; pg_read_all_data and CONNECT, for pg_dump
# Passwords come from JOBSEARCHER_APP_PASSWORD, JOBSEARCHER_RO_PASSWORD and
# JOBSEARCHER_BACKUP_PASSWORD and are set on every run (so a run also syncs a changed .env value).
# The postgis extension is created here (by the superuser) for the geo queries of Step 2.
set -euo pipefail

: "${POSTGRES_USER:?POSTGRES_USER must be set}"
: "${POSTGRES_DB:?POSTGRES_DB must be set}"
for v in JOBSEARCHER_APP_PASSWORD JOBSEARCHER_RO_PASSWORD JOBSEARCHER_BACKUP_PASSWORD; do
  if [[ -z "${!v:-}" ]]; then
    echo "roles: $v must be set (see .env.example)" >&2
    exit 2
  fi
done

psql_su() {
  psql -v ON_ERROR_STOP=1 --no-psqlrc --quiet --username "$POSTGRES_USER" "$@"
}

# Object kinds for ALTER ... OWNER, by pg_class.relkind.
read -r -d '' RELKIND_SQL <<'EOSQL' || true
case c.relkind when 'v' then 'view' when 'm' then 'materialized view' when 'S' then 'sequence'
  when 'f' then 'foreign table' else 'table' end
EOSQL

# 1. Roles.
psql_su --dbname "$POSTGRES_DB" <<'EOSQL'
\getenv app_password JOBSEARCHER_APP_PASSWORD
\getenv ro_password JOBSEARCHER_RO_PASSWORD
\getenv backup_password JOBSEARCHER_BACKUP_PASSWORD
set lock_timeout = '30s';

select format('create role %I', r)
from unnest(array['jobsearcher_app', 'jobsearcher_ro', 'jobsearcher_backup']) as r
where not exists (select 1 from pg_roles where rolname = r)
\gexec

alter role jobsearcher_app with login nosuperuser nocreatedb nocreaterole noreplication nobypassrls
  password :'app_password';
alter role jobsearcher_ro with login nosuperuser nocreatedb nocreaterole noreplication nobypassrls
  password :'ro_password';
alter role jobsearcher_ro set default_transaction_read_only = on;
alter role jobsearcher_backup with login nosuperuser nocreatedb nocreaterole noreplication nobypassrls
  password :'backup_password';
alter role jobsearcher_backup set default_transaction_read_only = on;
grant pg_read_all_data to jobsearcher_backup;
EOSQL

# 2. The database: extension, privileges, ownership, default privileges.
psql_su --dbname "$POSTGRES_DB" --set app_db="$POSTGRES_DB" --set relkind_sql="$RELKIND_SQL" <<'EOSQL'
set lock_timeout = '30s';
create extension if not exists postgis;

revoke all on database :"app_db" from public;
grant connect, temporary on database :"app_db" to jobsearcher_app;
grant connect on database :"app_db" to jobsearcher_ro, jobsearcher_backup;
grant usage, create on schema public to jobsearcher_app;
grant usage on schema public to jobsearcher_ro;

-- Every relation of schema public that is not part of an extension (postgis keeps its owner).
select format('alter %s %s owner to jobsearcher_app', :relkind_sql, c.oid::regclass)
from pg_class c
join pg_namespace n on n.oid = c.relnamespace
where n.nspname = 'public'
  and c.relkind in ('r', 'p', 'v', 'm', 'S', 'f')
  and c.relowner <> 'jobsearcher_app'::regrole
  and not exists (select 1 from pg_depend d where d.classid = 'pg_class'::regclass
                  and d.objid = c.oid and d.deptype = 'e')
  and not (c.relkind = 'S' and exists (select 1 from pg_depend d
                  where d.classid = 'pg_class'::regclass and d.objid = c.oid
                  and d.refclassid = 'pg_class'::regclass and d.deptype in ('a', 'i')))
order by c.relkind = 'S', c.oid
\gexec

select format('alter %s %s owner to jobsearcher_app',
              case p.prokind when 'p' then 'procedure' when 'a' then 'aggregate'
                else 'function' end, p.oid::regprocedure)
from pg_proc p
join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public'
  and p.proowner <> 'jobsearcher_app'::regrole
  and not exists (select 1 from pg_depend d where d.classid = 'pg_proc'::regclass
                  and d.objid = p.oid and d.deptype = 'e')
\gexec

select format('alter type %s owner to jobsearcher_app', t.oid::regtype)
from pg_type t
join pg_namespace n on n.oid = t.typnamespace
where n.nspname = 'public'
  and t.typtype in ('c', 'd', 'e', 'r')
  and (t.typrelid = 0 or (select c.relkind from pg_class c where c.oid = t.typrelid) = 'c')
  and t.typowner <> 'jobsearcher_app'::regrole
  and not exists (select 1 from pg_depend d where d.classid = 'pg_type'::regclass
                  and d.objid = t.oid and d.deptype = 'e')
\gexec

-- jobsearcher_ro reads every table and view jobsearcher_app creates from now on, and the current ones.
alter default privileges for role jobsearcher_app in schema public grant select on tables to jobsearcher_ro;
grant select on all tables in schema public to jobsearcher_ro;
EOSQL

# 3. Summary: objects not owned by jobsearcher_app (extension members excluded) must be 0.
left="$(psql_su --dbname "$POSTGRES_DB" --tuples-only --no-align <<'EOSQL'
select count(*) from pg_class c join pg_namespace n on n.oid = c.relnamespace
where n.nspname = 'public' and c.relkind in ('r', 'p', 'v', 'm', 'f')
  and c.relowner <> 'jobsearcher_app'::regrole
  and not exists (select 1 from pg_depend d where d.classid = 'pg_class'::regclass
                  and d.objid = c.oid and d.deptype = 'e');
EOSQL
)"
echo "roles: jobsearcher_app, jobsearcher_ro, jobsearcher_backup ready; tables/views not owned by jobsearcher_app: ${left}"
if [[ "$left" != "0" ]]; then
  echo "roles: some objects still have another owner (see above)" >&2
  exit 1
fi
