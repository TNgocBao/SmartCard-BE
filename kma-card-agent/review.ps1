$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$project = Split-Path $root -Parent
$output = Join-Path $root 'target\review-classes'
$jdk = $env:JAVA_HOME
if (-not $jdk -or -not (Test-Path -LiteralPath "$jdk\bin\javac.exe")) {
    $jdk = 'C:\Program Files\Java\jdk-21.0.11'
}
if (-not (Test-Path -LiteralPath "$jdk\bin\javac.exe")) { throw 'Set JAVA_HOME to JDK 21 or newer.' }
New-Item -ItemType Directory -Force -Path $output | Out-Null
$sources = Get-ChildItem "$root\src\main\java", "$root\src\test\java" -Recurse -Filter '*.java' |
    ForEach-Object FullName
& "$jdk\bin\javac.exe" --release 21 -encoding UTF-8 -d $output @sources
if ($LASTEXITCODE -ne 0) { throw 'Review compilation failed.' }
$javaReport = Join-Path $root 'target\oracle-review.json'
& "$jdk\bin\java.exe" -cp $output vn.kma.agent.OracleReviewChecks $javaReport
if ($LASTEXITCODE -ne 0) { throw 'Inventory/HTTP review failed.' }
$webReport = Join-Path $root 'target\oracle-fe-review.xml'
Push-Location (Join-Path $project 'SmartCard-FE')
try {
    & node --test --test-reporter=junit "--test-reporter-destination=$webReport" tests/oracleReview.test.js
    if ($LASTEXITCODE -ne 0) { throw 'Frontend error review failed.' }
} finally { Pop-Location }
$java = Get-Content -LiteralPath $javaReport -Raw | ConvertFrom-Json
[xml]$web = Get-Content -LiteralPath $webReport -Raw
$webCases = @($web.SelectNodes('//testcase'))
if ($java.total -ne 70 -or $java.failed -ne 0 -or $webCases.Count -ne 30 -or
    $web.SelectNodes('//failure|//error|//skipped').Count -ne 0) {
    throw 'Expected 70 Java + 30 frontend checks, all passing.'
}
Write-Host 'SmartCard review: 100/100 passed (injected runtime; not Oracle VM).'
Write-Host "Reports: $javaReport and $webReport"
