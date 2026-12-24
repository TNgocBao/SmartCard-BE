param(
    [Parameter(Mandatory)][ValidateSet('Start', 'Stop')][string]$Action,
    [Parameter(Mandatory)][ValidatePattern('^[a-zA-Z0-9_-]{1,64}$')][string]$CardName,
    [ValidateRange(1024, 65535)][int]$Port = 9025
)
$ErrorActionPreference = 'Stop'
$stateRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot 'state'))
$runtimeRoot = Join-Path $stateRoot 'managed'
$executable = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot 'sdk\runtime\bin\jcsw.exe'))
$image = Join-Path $stateRoot "card-$CardName.bin"
$recordPath = Join-Path $runtimeRoot 'process.json'
New-Item -ItemType Directory -Force -Path $runtimeRoot | Out-Null
if (-not ('SimulatorProcess' -as [type])) {
    Add-Type -Path (Join-Path $PSScriptRoot 'SimulatorProcess.cs')
}

if ($Action -eq 'Start') {
    if (Test-Path -LiteralPath $recordPath) { throw 'A managed simulator is already recorded. Stop it before switching.' }
    if (-not (Test-Path -LiteralPath $executable)) { throw 'Oracle simulator executable is missing.' }
    $connection = New-Object Net.Sockets.TcpClient
    try {
        $occupied = $connection.ConnectAsync('127.0.0.1', $Port).Wait(500) -and $connection.Connected
    } catch { $occupied = $false }
    finally { $connection.Dispose() }
    if ($occupied) { throw "Port $Port belongs to another simulator. Stop the manually started simulator first." }
    $pending = Join-Path $runtimeRoot ($CardName + '-' + [guid]::NewGuid().ToString('N') + '.bin')
    $log = Join-Path $runtimeRoot ($CardName + '-' + [guid]::NewGuid().ToString('N') + '.log')
    $arguments = '-p={0} -o="{1}"' -f $Port, $pending
    if (Test-Path -LiteralPath $image) { $arguments += ' -i="{0}"' -f $image }
    $simulatorId = [SimulatorProcess]::Start($executable, $arguments, (Split-Path $executable), $log)
    $process = Get-Process -Id $simulatorId -ErrorAction Stop
    @{ pid = $simulatorId; startedAt = $process.StartTime.ToUniversalTime().Ticks;
        cardName = $CardName; image = $image; pending = $pending; log = $log } |
        ConvertTo-Json | Set-Content -LiteralPath $recordPath -Encoding UTF8
    Write-Output "Started simulator PID $simulatorId; log: $log"
} else {
    if (-not (Test-Path -LiteralPath $recordPath)) { throw 'No owned simulator process is recorded.' }
    $record = Get-Content -LiteralPath $recordPath -Raw | ConvertFrom-Json
    if ($record.cardName -ne $CardName -or $record.image -ne $image) { throw 'Active card does not match the stop request.' }
    $pendingPath = [IO.Path]::GetFullPath($record.pending)
    if (-not $pendingPath.StartsWith($runtimeRoot + '\', [StringComparison]::OrdinalIgnoreCase)) { throw 'Invalid pending image path.' }
    [SimulatorProcess]::Stop([int]$record.pid, $executable, [long]$record.startedAt)
    if (-not (Test-Path -LiteralPath $pendingPath) -or (Get-Item -LiteralPath $pendingPath).Length -eq 0) {
        throw 'Simulator stopped without a saved image. Previous card state was preserved; switching is blocked.'
    }
    if (Test-Path -LiteralPath $image) {
        [IO.File]::Replace($pendingPath, $image, "$image.previous", $true)
    } else { [IO.File]::Move($pendingPath, $image) }
    Remove-Item -LiteralPath $recordPath -Force
    Write-Output "Saved card state: $image"
}
