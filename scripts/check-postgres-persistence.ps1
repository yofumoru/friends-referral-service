$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
$previous = $env:POSTGRES_TESTS
try {
    $env:POSTGRES_TESTS = 'true'
    docker compose -f compose.test.yaml up -d --wait postgres-test
    if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL test container failed to start' }
    & .\mvnw.cmd '-Dtest=PostgresPersistenceTest' '-Dpostgres.persistence.phase=seed' test
    if ($LASTEXITCODE -ne 0) { throw 'Persistence seed failed' }
    docker compose -f compose.test.yaml stop postgres-test
    if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL test container failed to stop' }
    docker compose -f compose.test.yaml up -d --wait postgres-test
    if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL test container failed to restart' }
    & .\mvnw.cmd '-Dtest=PostgresPersistenceTest' '-Dpostgres.persistence.phase=verify' test
    if ($LASTEXITCODE -ne 0) { throw 'Persistence verification failed' }
} finally {
    if ($null -eq $previous) { Remove-Item Env:POSTGRES_TESTS -ErrorAction SilentlyContinue }
    else { $env:POSTGRES_TESTS = $previous }
    Pop-Location
}
