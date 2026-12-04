$ErrorActionPreference = "Stop"

$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$JarPath = Join-Path $Root "target\kma-card-agent-1.0.0.jar"
$ConfigPath = Join-Path $Root "agent.properties"
if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) {
    $env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.11'
}
$JavaExecutable = Join-Path $env:JAVA_HOME 'bin\java.exe'
if (-not (Test-Path $JavaExecutable)) { throw 'Không tìm thấy Java để chạy Local Card Agent.' }

$BuildScript = Join-Path $Root "build.ps1"
$NeedsBuild = -not (Test-Path -LiteralPath $JarPath)
if (-not $NeedsBuild) {
    $JarUpdated = (Get-Item -LiteralPath $JarPath).LastWriteTimeUtc
    $BuildInputs = @(Get-ChildItem -LiteralPath (Join-Path $Root 'src\main\java') -Recurse -Filter '*.java' -File)
    $BuildInputs += Get-Item -LiteralPath $BuildScript
    $NeedsBuild = @($BuildInputs | Where-Object { $_.LastWriteTimeUtc -gt $JarUpdated }).Count -gt 0
}
if ($NeedsBuild) {
    Write-Host "[RUN] JAR chưa có hoặc mã nguồn đã thay đổi, tự động build lại agent..."
    & $BuildScript
    if ($LASTEXITCODE -ne 0) { throw 'Build Local Card Agent thất bại.' }
}

# Nạp socketprovider.jar của Oracle để chế độ SIMULATOR kết nối được tới jcsl.exe.
$SimHome = $env:JC_HOME_SIMULATOR
if (-not $SimHome) {
    $LocalSimulator = Join-Path $Root '..\oracle-simulator\sdk'
    if (Test-Path (Join-Path $LocalSimulator 'runtime\bin\jcsw.exe')) {
        $SimHome = (Resolve-Path $LocalSimulator).Path
    } else {
        $SimHome = 'D:\SmartCard\simulator'
    }
}
$ProviderJar = Join-Path $SimHome 'client\COMService\socketprovider.jar'
$JavaArgs = @()
$OracleMode = (Get-Content -LiteralPath $ConfigPath | Where-Object { $_ -match '^\s*agent\.transport\s*=\s*SIMULATOR\s*$' }).Count -gt 0
if (Test-Path $ProviderJar) {
    Write-Host "[RUN] Nạp Oracle socket provider: $ProviderJar"
    $JavaArgs += @('--module-path', $ProviderJar, '--add-modules', 'ALL-MODULE-PATH')
} else {
    if ($OracleMode) { throw "Chế độ Oracle cần socketprovider.jar tại $ProviderJar." }
    Write-Warning "[RUN] KHÔNG tìm thấy $ProviderJar — chế độ SIMULATOR sẽ báo SIMULATOR_PROVIDER_MISSING."
    Write-Warning "[RUN] Đặt JC_HOME_SIMULATOR trỏ đúng thư mục cài Java Card Simulator (ví dụ D:\SmartCard\simulator)."
}

& $JavaExecutable @JavaArgs -jar $JarPath $ConfigPath
