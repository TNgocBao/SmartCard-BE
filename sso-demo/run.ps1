$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try { & node server.js; if ($LASTEXITCODE -ne 0) { throw 'SSO demo stopped with an error.' } }
finally { Pop-Location }
