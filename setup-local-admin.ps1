# Local SmartCard lab only. Apply the user-requested admin / 123456 logins.
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
Push-Location $PSScriptRoot
try {
    $docker = (Get-Command docker -ErrorAction Stop).Source
    & $docker info --format '{{.ServerVersion}}'
    if ($LASTEXITCODE -ne 0) { throw 'Cannot access Docker Engine. Run this script in your normal PowerShell window.' }

    & $docker compose up -d --wait database
    if ($LASTEXITCODE -ne 0) { throw 'MySQL did not become healthy.' }

    # Use the current root password from inside the database container.
    $mysql = 'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysql --user=root --batch --skip-column-names kma_idp'
    $adminCount = 'SELECT COUNT(*) FROM account WHERE username = ''admin'';' | & $docker compose exec -T database sh -c $mysql
    if ($LASTEXITCODE -ne 0 -or "$adminCount".Trim() -ne '1') {
        throw 'Expected one existing web admin. Wait for the backend to finish its first startup, then retry.'
    }

    $sql = @'
CREATE USER IF NOT EXISTS 'admin'@'%' IDENTIFIED BY '123456';
ALTER USER 'admin'@'%' IDENTIFIED BY '123456';
GRANT ALL PRIVILEGES ON kma_idp.* TO 'admin'@'%';
START TRANSACTION;
UPDATE credential c JOIN account a ON a.id = c.account_id
SET c.secret_hash = '$2a$12$lnNrJdobEMvk.2st.sRE3eNs3IwZmXpIDec.BER4P7ZdVSqlHkKcS'
WHERE a.username = 'admin' AND c.credential_type = 'PASSWORD' AND c.status = 'ACTIVE';
SELECT CONCAT('Updated web password credentials: ', ROW_COUNT());
UPDATE idp_session s JOIN account a ON a.id = s.account_id
SET s.status = 'REVOKED' WHERE a.username = 'admin' AND s.status = 'ACTIVE';
UPDATE refresh_token t JOIN account a ON a.id = t.account_id
SET t.status = 'REVOKED' WHERE a.username = 'admin' AND t.status = 'ACTIVE';
COMMIT;
'@
    $sql | & $docker compose exec -T database sh -c $mysql
    if ($LASTEXITCODE -ne 0) { throw 'Could not apply the local admin logins.' }

    & $docker compose exec -T -e MYSQL_PWD=123456 database mysql --protocol=TCP -h 127.0.0.1 -u admin --batch --skip-column-names -e 'SELECT CURRENT_USER(), DATABASE();' kma_idp
    if ($LASTEXITCODE -ne 0) { throw 'The MySQL admin login verification failed.' }

    $loginBody = @{ username = 'admin'; password = '123456' } | ConvertTo-Json
    $login = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:18080/api/v1/auth/password' -ContentType 'application/json' -Body $loginBody
    Write-Host 'Verified: MySQL admin / 123456 and web admin / 123456.'
    Write-Host 'Workbench: SmartCard Local, 127.0.0.1:13306, schema kma_idp.'
    Write-Host 'Web MFA, if requested, remains enabled.'
} finally {
    Pop-Location
}
