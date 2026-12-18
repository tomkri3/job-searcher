#!/bin/bash
# Re-applies roles, passwords, owners and grants on an existing install (idempotent):
#   docker compose exec db bash /jobsearcher-db/migrate-roles.sh
set -euo pipefail
exec bash "$(dirname "${BASH_SOURCE[0]}")/init/roles.bash"
