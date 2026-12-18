#!/bin/bash
# Runs once, on the first start of an empty pgdata directory (docker-entrypoint-initdb.d), as the
# superuser POSTGRES_USER. Creates the roles jobsearcher_app, jobsearcher_ro and jobsearcher_backup
# and the postgis extension; see roles.bash, which db/migrate-roles.sh also runs on an existing install.
set -euo pipefail

bash "$(dirname "${BASH_SOURCE[0]}")/roles.bash"
echo "01-init.sh: roles created"
