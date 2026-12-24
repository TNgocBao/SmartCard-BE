param([switch]$Replace, [ValidateRange(1, 65535)][int]$Port = 9025)
$ErrorActionPreference = 'Stop'
if (!$env:JAVA_HOME -or !(Test-Path "$env:JAVA_HOME\bin\java.exe")) { $env:JAVA_HOME='C:\Program Files\Java\jdk-21.0.11' }
$ifNeededSimulator = Join-Path $PSScriptRoot '..\..\oracle-simulator\sdk'
if (!$env:JC_HOME_SIMULATOR) {
    if (Test-Path (Join-Path $ifNeededSimulator 'runtime\bin\jcsw.exe')) {
        $env:JC_HOME_SIMULATOR = (Resolve-Path $ifNeededSimulator).Path
    } else {
        $env:JC_HOME_SIMULATOR='D:\SmartCard\simulator'
    }
}
$sim=$env:JC_HOME_SIMULATOR
$cap="$PSScriptRoot\build\cap\kma\idp\card\javacard\card.cap"
if (!(Test-Path $cap)) { throw 'Run build.ps1 first' }
$installArguments=@($cap,"$sim\samples\client.config.properties")
if($Replace){$installArguments+='--replace'}
$installArguments+=@('--port', "$Port")
& "$env:JAVA_HOME\bin\java.exe" -p "$sim\client\AMService\amservice.jar;$sim\client\COMService\socketprovider.jar" --add-modules ALL-MODULE-PATH -cp "$PSScriptRoot\build\tools" InstallApplet @installArguments
if ($LASTEXITCODE -ne 0) { throw 'Simulator installation failed; inspect simulator and secure-channel configuration' }
