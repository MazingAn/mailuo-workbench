[CmdletBinding()]
param([string] $Distro = 'MailuoDev')
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$runId = [Guid]::NewGuid().ToString('N')
$qaDatabase = 'mailuo_qa_' + $runId
$qaMongo = 'mailuo_health_qa_' + $runId
$qaFolder = Join-Path ([IO.Path]::GetTempPath()) $qaDatabase
$logPath = Join-Path $qaFolder 'maven-test.log'
[IO.Directory]::CreateDirectory($qaFolder) | Out-Null
$variables = @('MAILUO_SQL_URL','MAILUO_SQL_USERNAME','MAILUO_SQL_PASSWORD','MAILUO_MODELS_MASTER_KEY','MAILUO_DIRECTORY_TEST_MONGO','MAILUO_MONGODB_URI','MAILUO_ORIGINALS_ROOT')
$savedEnvironment = @{}
foreach ($key in $variables) { $savedEnvironment[$key] = [Environment]::GetEnvironmentVariable($key, 'Process') }
$created = $false
$testMongo = $null
Push-Location $projectRoot
try {
    & python (Join-Path $PSScriptRoot 'check-repository.py')
    if ($LASTEXITCODE -ne 0) { throw '仓库布局或暂存内容检查失败' }
    & (Join-Path $PSScriptRoot 'dev-databases.ps1') start -Distro $Distro
    # The regression suite builds many indexes. Give it its own mongod and file descriptor budget.
    $image = & wsl.exe --distribution $Distro --user root --exec docker inspect --format '{{.Image}}' mailuo-dev-mongodb-1
    if ($LASTEXITCODE -ne 0 -or $image -notmatch '^sha256:[a-f0-9]{64}$') { throw '无法确定本机测试使用的 MongoDB 镜像' }
    $testMongo = & wsl.exe --distribution $Distro --user root --exec docker run --detach --rm --pull=never --name "mailuo-qa-mongo-$runId" --ulimit nofile=65536:65536 --tmpfs /data/db --tmpfs /data/configdb --publish '127.0.0.1::27017' $image --wiredTigerCacheSizeGB 0.25
    if ($LASTEXITCODE -ne 0 -or $testMongo -notmatch '^[a-f0-9]{64}$') { throw '未能启动独立的 MongoDB 测试进程' }
    $binding = & wsl.exe --distribution $Distro --user root --exec docker port $testMongo 27017/tcp
    if ($LASTEXITCODE -ne 0 -or $binding -notmatch '^127\.0\.0\.1:(\d+)$') { throw '无法取得隔离 MongoDB 的回环端口' }
    $mongoBase = "mongodb://127.0.0.1:$($matches[1])"
    & wsl.exe --distribution $Distro --user root --exec docker exec mailuo-dev-postgres-1 createdb -U mailuo $qaDatabase
    if ($LASTEXITCODE -ne 0) { throw '未能创建隔离测试数据库' }
    $created = $true
    $databaseConfig = @{}
    foreach ($line in Get-Content -LiteralPath (Join-Path $PSScriptRoot '.env.local') -Encoding UTF8) {
        if ($line -match '^([A-Za-z_]+)=(.*)$') { $databaseConfig[$matches[1]] = $matches[2].Trim().Trim('"').Trim("'") }
    }
    if (-not $databaseConfig['MAILUO_DEV_PG_PASSWORD']) { throw '缺少本机开发关系库凭据' }
    $env:MAILUO_SQL_URL = 'jdbc:postgresql://127.0.0.1:5432/' + $qaDatabase
    $env:MAILUO_SQL_USERNAME = 'mailuo'
    $env:MAILUO_SQL_PASSWORD = $databaseConfig['MAILUO_DEV_PG_PASSWORD']
    $randomBytes = New-Object byte[] 32
    $random = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $random.GetBytes($randomBytes) } finally { $random.Dispose() }
    $env:MAILUO_MODELS_MASTER_KEY = [Convert]::ToBase64String($randomBytes)
    $env:MAILUO_DIRECTORY_TEST_MONGO = $mongoBase
    $env:MAILUO_MONGODB_URI = $mongoBase + '/' + $qaMongo
    $env:MAILUO_ORIGINALS_ROOT = Join-Path $qaFolder 'originals'
    & (Join-Path $PSScriptRoot 'mvn.cmd') -f (Join-Path $projectRoot 'backend/pom.xml') -o -q test *> $logPath
    if ($LASTEXITCODE -ne 0) { throw "基础设施回归失败，日志位于 $logPath" }
    Write-Output 'Java 基础设施回归通过。'
    $clientRoot = Join-Path $projectRoot 'frontend'
    Push-Location $clientRoot
    try {
        & npm.cmd run test:agent
        if ($LASTEXITCODE -ne 0) { throw 'Tauri Harness 回归失败' }
        & npm.cmd run build
        if ($LASTEXITCODE -ne 0) { throw 'Tauri 前端架构、类型检查或构建失败' }
    } finally { Pop-Location }
    Write-Output "回归完成，记录位于 $logPath"
} finally {
    if ($testMongo -match '^[a-f0-9]{64}$') {
        & wsl.exe --distribution $Distro --user root --exec docker stop $testMongo | Out-Null
        if ($LASTEXITCODE -ne 0) { Write-Warning "未能停止本次测试 MongoDB 容器 $testMongo" }
    }
    if ($created) {
        # 只清理本次生成的数据库，名称始终由本脚本生成。
        if ($qaDatabase -notmatch '^mailuo_qa_[a-f0-9]{32}$' -or $qaMongo -notmatch '^mailuo_health_qa_[a-f0-9]{32}$') { throw '隔离库名称校验失败' }
        & wsl.exe --distribution $Distro --user root --exec docker exec mailuo-dev-postgres-1 dropdb -U mailuo $qaDatabase
        if ($LASTEXITCODE -ne 0) { Write-Warning "测试关系库未能清理：$qaDatabase" }
    }
    foreach ($key in $variables) { [Environment]::SetEnvironmentVariable($key, $savedEnvironment[$key], 'Process') }
    Pop-Location
}
