param()
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
& docker info --format '{{.ServerVersion}}'
if ($LASTEXITCODE -ne 0) {
    throw 'Khong truy cap duoc Docker Engine. Mo Docker Desktop va chay script bang PowerShell co quyen Docker.'
}
# The GUID project owns only the disposable test containers; no app volumes are mounted.
$project = 'smartcard-verify-' + [guid]::NewGuid().ToString('N').Substring(0, 12)
$compose = @('compose', '--project-name', $project, '--file', 'compose.verify.yaml')
$evidence = Join-Path $PSScriptRoot 'target/mysql-verification'
New-Item -ItemType Directory -Force -Path $evidence | Out-Null
$exitCode = 1
try {
    & docker @compose config --quiet
    if ($LASTEXITCODE -ne 0) { throw 'Invalid verification Compose configuration.' }
    & docker @compose run --build --rm checks 2>&1 |
        Tee-Object -FilePath (Join-Path $evidence 'docker-run.log')
    $exitCode = $LASTEXITCODE
    if ($exitCode -ne 0) { throw "MySQL verification failed (exit $exitCode). See target/mysql-verification/docker-run.log." }
} finally {
    & docker @compose down --remove-orphans
    if ($LASTEXITCODE -ne 0) { Write-Warning "Cleanup failed. Project: $project" }
}
exit $exitCode
