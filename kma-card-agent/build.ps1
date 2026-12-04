$ErrorActionPreference = "Stop"

$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$SrcDir = Join-Path $Root "src\main\java"
$OutDir = Join-Path $Root "target\classes"
$JarPath = Join-Path $Root "target\kma-card-agent-1.0.0.jar"
if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME 'bin\javac.exe'))) {
    $env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.11'
}
$JavacExecutable = Join-Path $env:JAVA_HOME 'bin\javac.exe'
$JarExecutable = Join-Path $env:JAVA_HOME 'bin\jar.exe'
if (-not (Test-Path $JavacExecutable) -or -not (Test-Path $JarExecutable)) { throw 'Không tìm thấy JDK để build Local Card Agent.' }

if (Test-Path $OutDir) { Remove-Item -Recurse -Force $OutDir }
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

$JavaFiles = Get-ChildItem -Path $SrcDir -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }

Write-Host "[BUILD] Đang biên dịch $($JavaFiles.Count) file Java (target Java 21 LTS)..."
& $JavacExecutable --release 21 -encoding UTF-8 -d $OutDir @JavaFiles
if ($LASTEXITCODE -ne 0) { throw "Card Agent compilation failed." }

Write-Host "[BUILD] Đang đóng gói $JarPath..."
& $JarExecutable --create --file $JarPath --main-class vn.kma.agent.Main -C $OutDir .
if ($LASTEXITCODE -ne 0) { throw "Card Agent packaging failed." }

Write-Host "[BUILD] Thành công! Chạy lệnh .\run.ps1 để khởi động Local Card Agent."
