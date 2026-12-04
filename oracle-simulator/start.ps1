$ErrorActionPreference = 'Stop'

$simulatorHome = Join-Path $PSScriptRoot 'sdk'
$executable = Join-Path $simulatorHome 'runtime\bin\jcsw.exe'
if (-not (Test-Path -LiteralPath $executable)) {
    throw 'Thiếu Oracle Simulator. Cần có oracle-simulator\sdk\runtime\bin\jcsw.exe.'
}

$stateDirectory = Join-Path $PSScriptRoot 'state'
New-Item -ItemType Directory -Force -Path $stateDirectory | Out-Null
$cardImage = Join-Path $stateDirectory 'card-image.bin'
$processLog = Join-Path $stateDirectory 'jcsw.log'
$arguments = @('-p=9025', "-o=$cardImage")
if (Test-Path -LiteralPath $cardImage) { $arguments += "-i=$cardImage" }

Write-Host 'Oracle Simulator đang mở cổng 127.0.0.1:9025. Giữ cửa sổ này chạy trong lúc demo.'
Write-Host "Trạng thái thẻ được lưu tại $cardImage khi simulator dừng bình thường."
Write-Host "Log APDU của agent: $(Join-Path $stateDirectory 'oracle-apdu.log')"
Write-Host "Log tiến trình jcsw: $processLog"
Push-Location (Join-Path $simulatorHome 'runtime\bin')
try {
    & $executable @arguments 2>&1 | Tee-Object -FilePath $processLog
    if ($LASTEXITCODE -ne 0) { throw "Oracle Simulator đã dừng với mã $LASTEXITCODE." }
} finally {
    Pop-Location
}
