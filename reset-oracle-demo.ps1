param()
$ErrorActionPreference = 'Stop'

# Archive the virtual-card inventory. Accounts, credentials, MySQL and SSO are not modified.
$project = [IO.Path]::GetFullPath($PSScriptRoot)
$state = [IO.Path]::GetFullPath((Join-Path $project 'oracle-simulator\state'))
$backupRoot = [IO.Path]::GetFullPath((Join-Path $project 'target\oracle-card-backups'))
$backup = [IO.Path]::GetFullPath((Join-Path $backupRoot ('state-' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '-' + [guid]::NewGuid().ToString('N').Substring(0,8))))
if ($state -ne (Join-Path $project 'oracle-simulator\state') -or -not $backup.StartsWith($project + '\', [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Unexpected inventory or backup path.'
}
foreach ($path in @($state, (Join-Path $project 'target'), $backupRoot)) {
    if ((Test-Path -LiteralPath $path) -and ((Get-Item -LiteralPath $path).Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw "Inventory and backup paths must not be links: $path"
    }
}
if (Test-Path -LiteralPath (Join-Path $state 'managed\process.json')) {
    throw 'Oracle is still recorded as running. Stop Agent and wait for its shutdown to finish.'
}
foreach ($port in @(18787,9025)) {
    $connection = [Net.Sockets.TcpClient]::new()
    try { $open = $connection.ConnectAsync('127.0.0.1',$port).Wait(500) -and $connection.Connected }
    catch { $open = $false } finally { $connection.Dispose() }
    if ($open) { throw "Port $port is in use. Stop Agent/Oracle before resetting the demo inventory." }
}

New-Item -ItemType Directory -Force -Path $backupRoot | Out-Null
$guard = $null
try {
    $lock = Join-Path $state 'inventory.lock'
    # Keep Agent out until the verified archive and cleanup are complete.
    if (Test-Path -LiteralPath $lock) {
        $guard = [IO.File]::Open($lock,[IO.FileMode]::Open,[IO.FileAccess]::ReadWrite,[IO.FileShare]::Delete)
    }
    $manifest = @(Get-ChildItem -LiteralPath $state -Recurse -File | ForEach-Object {
        [pscustomobject]@{
            relativePath = $_.FullName.Substring($state.Length + 1)
            length = $_.Length
            sha256 = if ($_.Extension -eq '.lock') { $null } else { (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash }
        }
    })
    Write-Output "Verified inventory: $state"
    Write-Output "Verified backup: $backup"
    New-Item -ItemType Directory -Path $backup | Out-Null
    foreach ($entry in $manifest) {
        if ($null -eq $entry.sha256) { continue }
        $source = [IO.Path]::GetFullPath((Join-Path $state $entry.relativePath))
        $destination = [IO.Path]::GetFullPath((Join-Path $backup $entry.relativePath))
        if (-not $source.StartsWith($state + '\', [StringComparison]::OrdinalIgnoreCase) -or
            -not $destination.StartsWith($backup + '\', [StringComparison]::OrdinalIgnoreCase)) {
            throw 'Unexpected archive entry path.'
        }
        New-Item -ItemType Directory -Force -Path ([IO.Path]::GetDirectoryName($destination)) | Out-Null
        [IO.File]::Copy($source,$destination,$false)
        if ((Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash -ne $entry.sha256) {
            throw "Archive verification failed: $($entry.relativePath)"
        }
    }
    [IO.File]::WriteAllText($backup + '-manifest.json',($manifest | ConvertTo-Json -Depth 4))
    # Leave diagnostic logs and lock files in place; remove only archived card state.
    $activeFiles = @(Get-ChildItem -LiteralPath $state -File | Where-Object {
        $_.Name -like 'card-*.bin' -or $_.Name -like 'card-*.bin.previous' -or
        $_.Name -eq 'inventory.properties' -or $_.Name -eq 'reset.pending'
    })
    foreach ($file in $activeFiles) {
        $resolved = [IO.Path]::GetFullPath($file.FullName)
        if ([IO.Path]::GetDirectoryName($resolved) -ne $state) { throw 'Unexpected cleanup path.' }
        $entry = $manifest | Where-Object relativePath -eq $file.Name
        if ($null -eq $entry -or (Get-FileHash -LiteralPath $resolved -Algorithm SHA256).Hash -ne $entry.sha256) {
            throw "Card state changed after backup: $($file.Name)"
        }
    }
    foreach ($file in $activeFiles) { Remove-Item -LiteralPath $file.FullName }
    Write-Output "Verified archive; removed $($activeFiles.Count) active card-state files. Diagnostic logs were retained."
    Write-Output 'Start Agent, then refresh the card inventory once to create one new blank card on port 9025.'
} finally {
    if ($null -ne $guard) { $guard.Dispose() }
}
