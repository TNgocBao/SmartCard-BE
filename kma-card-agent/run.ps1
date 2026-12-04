$ErrorActionPreference = "Stop"

$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$JarPath = Join-Path $Root "target\kma-card-agent-1.0.0.jar"
$ConfigPath = Join-Path $Root "agent.properties"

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
}

# Nạp socketprovider.jar của Oracle để chế độ SIMULATOR kết nối được tới jcsl.exe.
$SimHome = $env:JC_HOME_SIMULATOR
if (-not $SimHome) { $SimHome = 'D:\SmartCard\simulator' }
$ProviderJar = Join-Path $SimHome 'client\COMService\socketprovider.jar'
$JavaArgs = @()
if (Test-Path $ProviderJar) {
    Write-Host "[RUN] Nạp Oracle socket provider: $ProviderJar"
    $JavaArgs += @('--module-path', $ProviderJar, '--add-modules', 'ALL-MODULE-PATH')
} else {
    Write-Warning "[RUN] KHÔNG tìm thấy $ProviderJar — chế độ SIMULATOR sẽ báo SIMULATOR_PROVIDER_MISSING."
    Write-Warning "[RUN] Đặt JC_HOME_SIMULATOR trỏ đúng thư mục cài Java Card Simulator (ví dụ D:\SmartCard\simulator)."
}

& java @JavaArgs -jar $JarPath $ConfigPath
