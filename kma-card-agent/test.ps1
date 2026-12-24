param([long[]]$Seeds = @(20261202, 20261203))
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$output = Join-Path $root 'target\checks'
$report = Join-Path (Split-Path $root -Parent) 'docs\CARD_FLOW_REVIEW.md'
$jdk = $env:JAVA_HOME
if (!$jdk -or !(Test-Path "$jdk\bin\javac.exe")) {
    $jdk = Get-ChildItem 'C:\Program Files\Java' -Directory -Filter 'jdk-*' |
        Sort-Object Name -Descending | Select-Object -First 1 -ExpandProperty FullName
}
if (!$jdk) { throw 'Set JAVA_HOME to a JDK 21 or newer installation.' }
$javac = Join-Path $jdk 'bin\javac.exe'
$java = Join-Path $jdk 'bin\java.exe'
New-Item -ItemType Directory -Force -Path $output | Out-Null
$sources = Get-ChildItem "$root\src\main\java", "$root\src\test\java" -Recurse -Filter '*.java' |
    ForEach-Object { $_.FullName }
& $javac --release 21 -encoding UTF-8 -d $output @sources
if ($LASTEXITCODE -ne 0) { throw 'Card agent test compilation failed.' }
& $java -cp $output vn.kma.agent.KeyRecoveryChecks
if ($LASTEXITCODE -ne 0) { throw 'PIN/PUK key envelope checks failed.' }
& $java -cp $output vn.kma.agent.OracleInventoryChecks
if ($LASTEXITCODE -ne 0) { throw 'Oracle inventory coordinator checks failed.' }
& $java -cp $output vn.kma.agent.CardFlowChecks
if ($LASTEXITCODE -ne 0) { throw 'Card lifecycle regression failed.' }
& $java -cp $output vn.kma.agent.InventoryChecks
if ($LASTEXITCODE -ne 0) { throw 'Card inventory access and lifecycle checks failed.' }
$previousMockStore = $env:KMA_MOCK_STORE
$env:KMA_MOCK_STORE = Join-Path $output ('portrait-' + [guid]::NewGuid().ToString('N'))
try {
    & $java -cp $output vn.kma.agent.PortraitChecks
    if ($LASTEXITCODE -ne 0) { throw 'Portrait protocol, image validation or authorization checks failed.' }
    & $java -cp $output vn.kma.agent.PortraitChecks write
    if ($LASTEXITCODE -ne 0) { throw 'Portrait restart fixture failed.' }
    & $java -cp $output vn.kma.agent.PortraitChecks read
    if ($LASTEXITCODE -ne 0) { throw 'Portrait restart verification failed.' }
} finally { $env:KMA_MOCK_STORE = $previousMockStore }
foreach ($seed in $Seeds) {
    & $java -cp $output vn.kma.agent.CardMatrixChecks $report $seed
    if ($LASTEXITCODE -ne 0) { throw "Card matrix failed with seed $seed. Review $report" }
}
Add-Content -LiteralPath $report -Encoding utf8 -Value "`nCác seed đã chạy thành công trong lượt này gồm $($Seeds -join ', '). Bảng chi tiết ghi lượt seed cuối cùng. Mỗi seed thay đổi dữ liệu nhị phân được sinh trong các nhóm APDU và RSA.`n"
Write-Host "Card checks passed. Report saved to $report"
