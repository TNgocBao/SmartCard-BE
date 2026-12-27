param([switch]$WithSimulator)
$ErrorActionPreference = 'Stop'

# Regression for the .NET Framework runtime used by OracleSimulatorRuntime.
# Opens only the read-only NUL device. Does not start a simulator or touch card files.
if (-not ('SimulatorProcess' -as [type])) {
    Add-Type -Path (Join-Path $PSScriptRoot 'SimulatorProcess.cs')
}
if (-not ('SimulatorNullInputProbe' -as [type])) {
    Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class SimulatorNullInputProbe {
    [DllImport("kernel32.dll", SetLastError=true)]
    public static extern uint GetFileType(IntPtr handle);
    [DllImport("kernel32.dll", SetLastError=true)]
    public static extern bool ReadFile(IntPtr handle, [Out] byte[] buffer, uint count, out uint read, IntPtr overlapped);
}
'@
}
$method = [SimulatorProcess].GetMethod('OpenNullInput', [Reflection.BindingFlags]'Static,NonPublic')
if ($null -eq $method) { throw 'Missing simulator stdin opener.' }
for ($round = 0; $round -lt 16; $round++) {
    $handle = $method.Invoke($null, $null)
    try {
        if ($handle.IsInvalid -or $handle.IsClosed) { throw 'NUL input handle is invalid.' }
        if ([SimulatorNullInputProbe]::GetFileType($handle.DangerousGetHandle()) -ne 2) {
            throw 'Simulator stdin is not a Windows character device.'
        }
        $buffer = New-Object byte[] 1
        [uint32]$read = 99
        if (-not [SimulatorNullInputProbe]::ReadFile($handle.DangerousGetHandle(), $buffer, 1, [ref]$read, [IntPtr]::Zero)) {
            throw 'Cannot read simulator stdin.'
        }
        if ($read -ne 0) { throw 'NUL stdin must return EOF.' }
    } finally {
        $handle.Dispose()
    }
    if (-not $handle.IsClosed) { throw 'Simulator stdin handle was not released.' }
}
Write-Output "SIMULATOR STDIN CHECKS PASSED: 16 open/read/close cycles; PowerShell $($PSVersionTable.PSVersion)"

if ($WithSimulator) {
    # A new blank card on a separate port. Never use the inventory or port 9025.
    $port = 19025
    $probe = New-Object Net.Sockets.TcpClient
    try { $occupied = $probe.ConnectAsync('127.0.0.1', $port).Wait(500) -and $probe.Connected }
    catch { $occupied = $false } finally { $probe.Dispose() }
    if ($occupied) { throw 'Verification port 19025 is occupied; no simulator was changed.' }

    $project = Split-Path $PSScriptRoot -Parent
    $directory = Join-Path $project ('target/oracle-start-' + [guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Force -Path $directory | Out-Null
    $executable = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot 'sdk/runtime/bin/jcsw.exe'))
    $image = Join-Path $directory 'blank-card.bin'
    $log = Join-Path $directory 'simulator.log'
    $simulator = $null
    try {
        $simulatorId = [SimulatorProcess]::Start($executable, ('-p={0} -o="{1}"' -f $port, $image), (Split-Path $executable), $log)
        $simulator = Get-Process -Id $simulatorId -ErrorAction Stop
        $startedAt = $simulator.StartTime.ToUniversalTime().Ticks
        $ready = $false
        for ($attempt = 0; $attempt -lt 30; $attempt++) {
            if ($simulator.HasExited) { throw "Verification simulator exited. See $log" }
            $connection = New-Object Net.Sockets.TcpClient
            try { $ready = $connection.ConnectAsync('127.0.0.1', $port).Wait(500) -and $connection.Connected }
            catch { $ready = $false } finally { $connection.Dispose() }
            if ($ready) { break }
            Start-Sleep -Milliseconds 500
        }
        if (-not $ready) { throw "Verification simulator did not open port 19025. See $log" }
        Write-Output 'ORACLE START PASS: separate blank card listening on 19025'
    } finally {
        if ($null -ne $simulator -and -not $simulator.HasExited) {
            [SimulatorProcess]::Stop($simulatorId, $executable, $startedAt)
        }
        if ($null -ne $simulator) { $simulator.Dispose() }
    }
    if (-not (Test-Path -LiteralPath $image) -or (Get-Item -LiteralPath $image).Length -eq 0) {
        throw 'Verification simulator did not save the blank card image.'
    }
    Write-Output "ORACLE SAVE PASS: blank state saved; evidence in $directory"
}
