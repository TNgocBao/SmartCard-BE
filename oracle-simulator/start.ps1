param(
    [ValidateRange(1, 65535)][int]$Port = 9025,
    [ValidatePattern('^[a-zA-Z0-9_-]{1,64}$')][string]$CardName = 'default'
)

$ErrorActionPreference = 'Stop'

$simulatorHome = Join-Path $PSScriptRoot 'sdk'
$executable = Join-Path $simulatorHome 'runtime\bin\jcsw.exe'
if (-not (Test-Path -LiteralPath $executable)) {
    throw 'Thiếu Oracle Simulator. Cần có oracle-simulator\sdk\runtime\bin\jcsw.exe.'
}

$connection = [System.Net.Sockets.TcpClient]::new()
try {
    $alreadyRunning = $connection.ConnectAsync('127.0.0.1', $Port).Wait(1000) -and $connection.Connected
} catch {
    $alreadyRunning = $false
} finally {
    $connection.Dispose()
}
if ($alreadyRunning) {
    Write-Host "Cổng 127.0.0.1:$Port đã được sử dụng. Kiểm tra simulator đang chạy trước khi tiếp tục."
    return
}

$stateDirectory = Join-Path $PSScriptRoot 'state'
New-Item -ItemType Directory -Force -Path $stateDirectory | Out-Null
$cardImage = if ($CardName -eq 'default') {
    Join-Path $stateDirectory 'card-image.bin'
} else {
    Join-Path $stateDirectory "card-$CardName.bin"
}
$processLog = Join-Path $stateDirectory ('jcsw-{0}-{1}.log' -f (Get-Date -Format 'yyyyMMdd-HHmmss-fff'), $PID)
$arguments = @("-p=$Port", "-o=$cardImage")
if (Test-Path -LiteralPath $cardImage) { $arguments += "-i=$cardImage" }

$lockPath = "$cardImage.lock"
try {
    $cardLock = [System.IO.File]::Open($lockPath, [System.IO.FileMode]::OpenOrCreate, [System.IO.FileAccess]::ReadWrite, [System.IO.FileShare]::None)
} catch {
    throw "Thẻ '$CardName' đang được simulator khác sử dụng."
}

Write-Host "Đang khởi động Oracle Simulator trên 127.0.0.1:$Port. Giữ cửa sổ này chạy trong lúc demo."
Write-Host "Trạng thái thẻ được lưu tại $cardImage khi simulator dừng bình thường."
Write-Host "Log APDU của agent: $(Join-Path $stateDirectory 'oracle-apdu.log')"
Write-Host "Log tiến trình jcsw: $processLog"
Push-Location (Join-Path $simulatorHome 'runtime\bin')
try {
    & $executable @arguments 2>&1 | Tee-Object -FilePath $processLog
    if ($LASTEXITCODE -ne 0) { throw "Oracle Simulator đã dừng với mã $LASTEXITCODE." }
} finally {
    Pop-Location
    $cardLock.Dispose()
}
