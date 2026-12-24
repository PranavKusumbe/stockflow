# Run from the repository root in PowerShell 7.
$ErrorActionPreference = 'Stop'
$env:COMPOSE_PROJECT_NAME = 'sfverify'
$env:DB_PORT = '15434'
$env:HTTP_PORT = '18080'
$env:METRICS_PORT = '19090'
$env:SPRING_DATASOURCE_URL = 'jdbc:postgresql://localhost:15434/stockflow_db'
if (!$env:DB_PASSWORD -and (Test-Path .env)) {
    $line = Get-Content .env | Where-Object { $_ -match '^DB_PASSWORD=' } | Select-Object -First 1
    if ($line) { $env:DB_PASSWORD = $line.Substring(12).Trim('"', "'") }
}
if (!$env:DB_PASSWORD) { throw 'Set DB_PASSWORD in your environment or .env' }
if (!$env:JWT_SECRET) {
    $env:JWT_SECRET = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(48))
}
docker compose up -d --wait postgres
if ($LASTEXITCODE) { throw 'Postgres failed to start' }
.\mvnw.cmd verify
if ($LASTEXITCODE) { throw 'Maven verification failed' }
docker compose up -d --build
if ($LASTEXITCODE) { throw 'Compose startup failed' }
python scripts/demo.py
if ($LASTEXITCODE) { throw 'Demo verification failed' }

