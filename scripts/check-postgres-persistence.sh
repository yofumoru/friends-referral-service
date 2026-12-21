#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
export POSTGRES_TESTS=true
compose() {
    docker compose -f compose.test.yaml "$@"
}
compose up -d --wait postgres-test
sh ./mvnw -Dtest=PostgresPersistenceTest -Dpostgres.persistence.phase=seed test
compose stop postgres-test
compose up -d --wait postgres-test
sh ./mvnw -Dtest=PostgresPersistenceTest -Dpostgres.persistence.phase=verify test
