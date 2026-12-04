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
    Write-Host "[RUN] JAR is missing or source changed; rebuilding agent..."
    & $BuildScript
}

# Load Oracle socketprovider.jar so SIMULATOR can connect to jcsl.exe.
$SimHome = $env:JC_HOME_SIMULATOR
if (-not $SimHome) { $SimHome = 'D:\SmartCard\simulator' }
$ProviderJar = Join-Path $SimHome 'client\COMService\socketprovider.jar'
$JavaArgs = @()
if (Test-Path $ProviderJar) {
    Write-Host "[RUN] Loading Oracle socket provider: $ProviderJar"
    $JavaArgs += @('--module-path', $ProviderJar, '--add-modules', 'ALL-MODULE-PATH')
} else {
    Write-Warning "[RUN] Could not find $ProviderJar; SIMULATOR mode will report SIMULATOR_PROVIDER_MISSING."
    Write-Warning "[RUN] Set JC_HOME_SIMULATOR to the Java Card Simulator installation directory (for example D:\SmartCard\simulator)."
}

$BackendCertPath = Join-Path $Root 'smartcart.local.crt'
if (Test-Path -LiteralPath $BackendCertPath) {
    $TrustStorePath = Join-Path $Root 'target\smartcart-truststore.p12'
    $TrustStorePassword = 'changeit'
    if (Test-Path -LiteralPath $TrustStorePath) {
        Remove-Item -LiteralPath $TrustStorePath -Force
    }
    & keytool -importcert -noprompt -alias smartcart-local -file $BackendCertPath `
        -keystore $TrustStorePath -storetype PKCS12 -storepass $TrustStorePassword
    if ($LASTEXITCODE -ne 0) { throw "Could not create backend TLS trust store from $BackendCertPath." }
    Write-Host "[RUN] Trusting backend certificate: $BackendCertPath"
    $JavaArgs += @(
        "-Djavax.net.ssl.trustStore=$TrustStorePath",
        '-Djavax.net.ssl.trustStoreType=PKCS12',
        "-Djavax.net.ssl.trustStorePassword=$TrustStorePassword"
    )
} else {
    Write-Warning "[RUN] Backend certificate not found at $BackendCertPath; using the JDK default trust store."
}

& java @JavaArgs -jar $JarPath $ConfigPath
