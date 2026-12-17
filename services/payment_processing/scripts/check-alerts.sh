#!/usr/bin/env bash
# Read-only monitoring probe. Use libpq environment settings or a local service file.
set -eu
directory=$(cd "$(dirname "$0")" && pwd)
export PGCONNECT_TIMEOUT="${PGCONNECT_TIMEOUT:-5}"
if ! findings=$(psql -X -w -qAt -v ON_ERROR_STOP=1 -F ' ' \
        -d "${PGDATABASE:-payment_db}" -f "$directory/incident-check.sql" 2>/dev/null); then
    echo 'event=payment_check status=unknown reason=database_check_failed' >&2
    exit 2
fi
if [[ -z "$findings" ]]; then
    echo 'event=payment_check status=ok'
    exit 0
fi
while read -r issue count; do
    printf 'event=payment_check status=review issue=%s count=%s\n' "$issue" "$count"
done <<< "$findings"
exit 1
