#!/bin/sh
# Execute inside the isolated PostgreSQL container after initialization.
set -eu
for service in contributor order payment; do
    for role in runtime migration; do
        for database in contributor order payment; do
            if [ "$service" = "$database" ]; then
                psql -X -w -U "${service}_${role}" -d "${database}_db" -c 'SELECT 1' >/dev/null
            elif psql -X -w -U "${service}_${role}" -d "${database}_db" -c 'SELECT 1'; then
                echo "Unexpected access by ${service}_${role} to ${database}_db" >&2
                exit 1
            fi
        done
    done
done
