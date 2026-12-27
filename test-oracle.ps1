param()
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$jdk = 'C:\Program Files\Java\jdk-21.0.11'
$sdk = Join-Path $PSScriptRoot 'oracle-simulator/sdk'
$executable = [IO.Path]::GetFullPath((Join-Path $sdk 'runtime/bin/jcsw.exe'))
$directory = Join-Path $PSScriptRoot ('target/oracle-verification-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $directory | Out-Null
$image = Join-Path $directory 'disposable-card.bin'
$expected = Join-Path $directory 'expected.properties'
$probe = [Net.Sockets.TcpClient]::new()
try {
    $occupied = $probe.ConnectAsync('127.0.0.1',19025).Wait(500) -and $probe.Connected
} catch { $occupied = $false } finally { $probe.Dispose() }
if ($occupied) { throw 'Verification port 19025 is occupied. No existing simulator was modified.' }
if (-not ('SimulatorProcess' -as [type])) { Add-Type -Path (Join-Path $PSScriptRoot 'oracle-simulator/SimulatorProcess.cs') }
$sources = Get-ChildItem kma-card-agent/src/main/java,kma-card-agent/src/test/java -Recurse -Filter '*.java' | ForEach-Object FullName
$classes = Join-Path $directory 'classes'
New-Item -ItemType Directory -Force -Path $classes | Out-Null
& "$jdk/bin/javac.exe" --release 21 -encoding UTF-8 -d $classes @sources
if ($LASTEXITCODE -ne 0) { throw 'Agent verification compilation failed.' }
$modulePath = Join-Path $sdk 'client/COMService/socketprovider.jar'
$simulatorId = $null
try {
    for ($round = 0; $round -lt 2; $round++) {
        $arguments = '-p=19025 -o="' + $image + '"'
        if ($round -eq 1) { $arguments += ' -i="' + $image + '"' }
        $simulatorId = [SimulatorProcess]::Start($executable,$arguments,(Split-Path $executable),(Join-Path $directory "simulator-$round.log"))
        $startedAt = (Get-Process -Id $simulatorId).StartTime.ToUniversalTime().Ticks
        $ready = $false
        for ($attempt=0; $attempt -lt 30; $attempt++) {
            $connection = [Net.Sockets.TcpClient]::new()
            try { $ready = $connection.ConnectAsync('127.0.0.1',19025).Wait(500) -and $connection.Connected }
            catch { $ready = $false } finally { $connection.Dispose() }
            if ($ready) { break }
            Start-Sleep -Milliseconds 500
        }
        if (!$ready) { throw "Disposable Oracle simulator did not become ready. See $directory" }
        if ($round -eq 0) {
            & ./SmartCard-FE/card-applet/install-simulator.ps1 -Port 19025
            if ($LASTEXITCODE -ne 0) { throw 'Installing CAP failed.' }
        }
        $mode = if ($round -eq 0) { 'write' } else { 'read' }
        & "$jdk/bin/java.exe" '-XX:+DisableAttachMechanism' -p $modulePath --add-modules ALL-MODULE-PATH -cp $classes vn.kma.agent.OracleAppletChecks --isolated-verification $mode $expected
        if ($LASTEXITCODE -ne 0) { throw "Oracle applet $mode verification failed." }
        [SimulatorProcess]::Stop($simulatorId,$executable,$startedAt)
        $simulatorId = $null
        if (!(Test-Path -LiteralPath $image) -or (Get-Item -LiteralPath $image).Length -eq 0) { throw 'Oracle did not save its state.' }
    }
    Write-Output "REAL ORACLE VERIFICATION PASSED. Evidence: $directory"
} finally {
    if ($null -ne $simulatorId) { [SimulatorProcess]::Stop($simulatorId,$executable,$startedAt) }
}
