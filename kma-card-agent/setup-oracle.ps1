$ErrorActionPreference = 'Stop'
$AppletDirectory = Join-Path $PSScriptRoot '..\SmartCard-FE\card-applet'
$LocalSimulator = Join-Path $PSScriptRoot '..\oracle-simulator\sdk'
if (-not $env:JC_HOME_SIMULATOR -and (Test-Path (Join-Path $LocalSimulator 'runtime\bin\jcsw.exe'))) {
    $env:JC_HOME_SIMULATOR = (Resolve-Path $LocalSimulator).Path
}

$simulatorRunning = $false
try {
    $tcp = New-Object System.Net.Sockets.TcpClient
    $tcp.Connect('127.0.0.1', 9025)
    $tcp.Close()
    $simulatorRunning = $true
} catch {
    $simulatorRunning = $false
}

if (-not $simulatorRunning) {
    $StartScript = Join-Path $PSScriptRoot '..\oracle-simulator\start.ps1'
    if (-not (Test-Path -LiteralPath $StartScript)) {
        throw 'Không tìm thấy oracle-simulator\start.ps1.'
    }
    Start-Process -FilePath 'powershell.exe' -ArgumentList @(
        '-NoProfile',
        '-ExecutionPolicy', 'Bypass',
        '-File', $StartScript
    ) -WindowStyle Hidden | Out-Null

    for ($i = 0; $i -lt 30; $i++) {
        Start-Sleep -Milliseconds 500
        try {
            $tcp = New-Object System.Net.Sockets.TcpClient
            $tcp.Connect('127.0.0.1', 9025)
            $tcp.Close()
            $simulatorRunning = $true
            break
        } catch {
            $simulatorRunning = $false
        }
    }
}

if (-not $simulatorRunning) {
    throw 'Oracle Simulator không mở được cổng 127.0.0.1:9025.'
}

if (-not (Test-Path (Join-Path $AppletDirectory 'build.ps1'))) {
    throw 'Không tìm thấy mã nguồn applet để build CAP.'
}

& (Join-Path $AppletDirectory 'build.ps1')
if ($LASTEXITCODE -ne 0) { throw 'Build CAP thất bại.' }

# The installer checks the existing instance. It retains identity, keys and profile
# when the compatible applet is already installed. Replacement is always explicit.
& (Join-Path $AppletDirectory 'install-simulator.ps1')
if ($LASTEXITCODE -ne 0) { throw 'Nạp CAP vào Oracle Simulator thất bại.' }

Write-Host 'Oracle Simulator đã có applet. Chạy .\run.ps1 để khởi động Agent.'
