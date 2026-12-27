#requires -Version 5.1
[CmdletBinding()]
param(
    [string]$FlywayPath = 'flyway',
    [switch]$Watch
)

$ErrorActionPreference = 'Stop'
$envFile = Join-Path $PSScriptRoot '.env'
$composeFile = Join-Path $PSScriptRoot 'compose.mysql-ha.yml'
$composeArgs = @('compose', '--env-file', $envFile, '-f', $composeFile)
$mysqlCommand = 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysql --protocol=TCP --host=127.0.0.1 --user=root --connect-timeout=3 --batch --raw --skip-column-names'
$groups = @(
    [pscustomobject]@{ Schema = 'ride_core'; Primary = 'core-primary'; Standby = 'core-standby'; PrimaryId = 101; StandbyId = 102; User = 'repl_core' }
    [pscustomobject]@{ Schema = 'ride_operations'; Primary = 'operations-primary'; Standby = 'operations-standby'; PrimaryId = 201; StandbyId = 202; User = 'repl_operations' }
)

function Invoke-MySql {
    param([string]$Service, [string]$Sql, [switch]$Probe)

    # Keep native errors in the buffer, including on Windows PowerShell 5.1.
    $ErrorActionPreference = 'Continue'
    $output = $Sql | & docker @composeArgs exec -T $Service sh -c $mysqlCommand 2>&1
    if ($LASTEXITCODE -eq 0) { return $output }
    if ($Probe) { return }

    # MySQL syntax errors can quote the SQL and its credentials.
    $code = [regex]::Match(($output -join "`n"), 'ERROR [0-9]+').Value
    throw "MySQL command failed on $Service ($code). Check readiness and configuration."
}

function Wait-MySql {
    param([string]$Service, [int]$ServerId)

    $deadline = (Get-Date).AddMinutes(2)
    do {
        $identity = Invoke-MySql $Service 'SELECT @@server_id, @@GLOBAL.gtid_mode;' -Probe
        if ($identity) {
            if ($identity -ne "$ServerId`tON") {
                throw "Unexpected MySQL server ID or GTID mode on $Service."
            }
            return
        }
        Start-Sleep -Seconds 2
    } while ((Get-Date) -lt $deadline)
    throw "$Service is not ready. Check Compose logs and the initial root password in deploy/.env."
}

function Get-ReplicationStatus {
    param([string]$Service)

    $rows = @(Invoke-MySql $Service @'
SELECT c.HOST, c.PORT, c.AUTO_POSITION, c.SSL_ALLOWED,
       s.SERVICE_STATE, a.SERVICE_STATE, s.LAST_ERROR_NUMBER
FROM performance_schema.replication_connection_configuration AS c
JOIN performance_schema.replication_connection_status AS s USING (CHANNEL_NAME)
JOIN performance_schema.replication_applier_status AS a USING (CHANNEL_NAME);
'@)
    if ($rows.Count -gt 1) { throw "Multiple replication channels on $Service. Check its role before continuing." }
    if ($rows.Count -eq 1) { return ,($rows[0] -split "`t") }
}

function Initialize-Replication {
    param($Group)

    Wait-MySql $Group.Primary $Group.PrimaryId
    Wait-MySql $Group.Standby $Group.StandbyId
    $upstream = Invoke-MySql $Group.Primary 'SELECT COUNT(*) FROM performance_schema.replication_connection_configuration;'
    $readOnly = Invoke-MySql $Group.Primary 'SELECT @@GLOBAL.read_only;'
    if ($upstream -ne '0' -or $readOnly -ne '0') {
        throw "$($Group.Primary) is not an independent writable primary. Check the current roles."
    }

    $status = Get-ReplicationStatus $Group.Standby
    if ($status -and (($status[0..3] -join ':') -ne "$($Group.Primary):3306:1:YES")) {
        throw "Unexpected replication source or connection settings on $($Group.Standby). Check the current roles."
    }
    if (-not $status) {
        $schemas = Invoke-MySql $Group.Standby @'
SELECT COUNT(*) FROM information_schema.SCHEMATA
WHERE SCHEMA_NAME NOT IN ('mysql','sys','information_schema','performance_schema');
'@
        if ($schemas -ne '0') { throw "$($Group.Standby) contains data without a replication channel. Check the volume before initializing it." }

        # MySQL 8.0 limits replication passwords to 32 characters.
        $bytes = New-Object byte[] 16
        $random = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $random.GetBytes($bytes) } finally { $random.Dispose() }
        $replicationPassword = [BitConverter]::ToString($bytes).Replace('-', '')
        $null = Invoke-MySql $Group.Primary @"
CREATE USER IF NOT EXISTS '$($Group.User)'@'%' IDENTIFIED BY '$replicationPassword' REQUIRE SSL;
ALTER USER '$($Group.User)'@'%' IDENTIFIED BY '$replicationPassword' REQUIRE SSL;
GRANT REPLICATION SLAVE ON *.* TO '$($Group.User)'@'%';
"@
        $null = Invoke-MySql $Group.Standby @"
CHANGE REPLICATION SOURCE TO
    SOURCE_HOST = '$($Group.Primary)', SOURCE_PORT = 3306,
    SOURCE_USER = '$($Group.User)', SOURCE_PASSWORD = '$replicationPassword',
    SOURCE_AUTO_POSITION = 1, SOURCE_SSL = 1;
"@
    }

    $null = Invoke-MySql $Group.Standby 'SET PERSIST super_read_only = ON;'
    if (-not $status -or $status[4] -eq 'OFF' -or $status[5] -eq 'OFF') {
        $null = Invoke-MySql $Group.Standby 'START REPLICA;'
    }
    $deadline = (Get-Date).AddSeconds(40)
    do {
        $status = Get-ReplicationStatus $Group.Standby
        if ($status[4] -eq 'ON' -and $status[5] -eq 'ON') { return }
        Start-Sleep -Seconds 2
    } while ((Get-Date) -lt $deadline)
    throw "Replication is not ready on $($Group.Standby). Run SHOW REPLICA STATUS on the standby."
}

function Invoke-Migration {
    param($Group, [string]$Flyway)

    $portMapping = & docker @composeArgs port $Group.Primary 3306
    if ($LASTEXITCODE -ne 0 -or $portMapping -notmatch '^127\.0\.0\.1:([0-9]+)$') {
        throw "Expected a loopback port mapping for $($Group.Primary)."
    }
    $port = $Matches[1]
    $schema = $Group.Schema
    $location = (Join-Path $PSScriptRoot "mysql\migrations\$schema").Replace('\', '/')
    $password = & docker @composeArgs exec -T $Group.Primary printenv MYSQL_ROOT_PASSWORD
    if ($LASTEXITCODE -ne 0 -or -not $password -or $password -is [array]) {
        throw "Could not read the MySQL root password for $($Group.Primary)."
    }

    $null = Invoke-MySql $Group.Primary "CREATE DATABASE IF NOT EXISTS $schema CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"
    $previousPassword = $env:FLYWAY_PASSWORD
    try {
        $env:FLYWAY_PASSWORD = $password
        & $Flyway "-url=jdbc:mysql://127.0.0.1:$port/$schema" '-user=root' `
            "-locations=filesystem:$location" "-schemas=$schema" "-defaultSchema=$schema" `
            '-table=flyway_schema_history' '-baselineOnMigrate=false' '-validateOnMigrate=true' migrate
        if ($LASTEXITCODE -ne 0) { throw "Flyway migration failed for $schema." }
    } finally {
        [Environment]::SetEnvironmentVariable('FLYWAY_PASSWORD', $previousPassword, 'Process')
    }

    $gtid = (Invoke-MySql $Group.Primary 'SELECT @@GLOBAL.gtid_executed;') -join ''
    if ($gtid -notmatch '\A[0-9a-fA-F:,\-]+\z') { throw "Unexpected GTID set for $schema." }
    $replayed = Invoke-MySql $Group.Standby "SELECT WAIT_FOR_EXECUTED_GTID_SET('$gtid', 30);"
    if ($replayed -ne '0') { throw "Standby did not catch up with the $schema migration." }
    Write-Host "$schema is ready. Primary: 127.0.0.1:$port. Standby caught up."
}

if (-not (Test-Path -LiteralPath $envFile -PathType Leaf)) {
    throw 'Create deploy/.env with MYSQL_HA_ROOT_PASSWORD before starting MySQL.'
}
$controller = Join-Path $PSScriptRoot 'mysql\watch-mysql-ha.mjs'
$roleDirectory = Join-Path $PSScriptRoot '.mysql-ha.local'
$existingRoles = Test-Path -Path (Join-Path $roleDirectory '*.json') -PathType Leaf
if ($existingRoles -and -not $Watch) {
    throw 'Managed MySQL roles exist. Restart with -Watch to resume the elected writers.'
}
if ($Watch -and -not (Get-Command node -CommandType Application -ErrorAction SilentlyContinue)) {
    throw 'Node.js is required when starting with -Watch.'
}
if ($existingRoles) {
    & docker @composeArgs up -d --no-recreate
    if ($LASTEXITCODE -ne 0) { throw 'Docker Compose could not start the existing MySQL containers.' }
    & node $controller
    exit $LASTEXITCODE
}
$flyway = Get-Command $FlywayPath -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $flyway) { throw 'Flyway CLI is required. Put it on PATH or provide -FlywayPath.' }

& docker @composeArgs up -d --no-recreate
if ($LASTEXITCODE -ne 0) { throw 'Docker Compose could not start the MySQL containers.' }

foreach ($group in $groups) {
    Write-Host "Checking replication for $($group.Schema)..."
    Initialize-Replication $group
    Invoke-Migration $group $flyway.Path
}
if ($Watch) {
    & node $controller
    exit $LASTEXITCODE
}
