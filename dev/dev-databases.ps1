[CmdletBinding()]
param(
    [Parameter(Position=0)][ValidateSet('install','start','status','stop')][string] $Action = 'status',
    [ValidatePattern('^[A-Za-z0-9_.-]+$')][string] $Distro = 'MailuoDev'
)
$ErrorActionPreference = 'Stop'
$wsl = (Get-Command wsl.exe).Source
$distroNames = @(& $wsl --list --quiet | ForEach-Object { ($_ -replace [char]0,'').Trim() })
if ($Distro -notin $distroNames) { throw "未注册 WSL 发行版 $Distro，请先按 dev/README.md 准备 WSL 2 和 Docker。"}
$running = @(& $wsl --list --quiet --running | ForEach-Object { ($_ -replace [char]0,'').Trim() })
if ($Action -in 'status','stop' -and $Distro -notin $running) {
    Write-Output "WSL $Distro 已停止，开发数据库未运行。"
    return
}

function Invoke-Linux([string[]] $Arguments, [string] $Step, [string] $WorkingDirectory = '/') {
    & $wsl --distribution $Distro --user root --cd $WorkingDirectory --exec @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Step 失败（WSL $Distro，退出码 $LASTEXITCODE）。请查看上方命令输出。" }
}

function Wait-WindowsPort([int] $Port) {
    $timer = [Diagnostics.Stopwatch]::StartNew()
    do {
        $client = New-Object Net.Sockets.TcpClient
        try {
            if ($client.ConnectAsync('127.0.0.1', $Port).Wait(500) -and $client.Connected) { return }
        } catch {
            # Windows 的 WSL 回环转发可能晚于容器的健康检查。
        } finally {
            $client.Dispose()
        }
        Start-Sleep -Milliseconds 200
    } while ($timer.Elapsed.TotalSeconds -lt 8)
    throw "容器已通过健康检查，但 Windows 连不上 127.0.0.1:${Port}。请检查 WSL 回环端口转发。"
}
if ($Action -eq 'status') {
    Invoke-Linux @('docker','ps','-a','--filter','label=com.docker.compose.project=mailuo-dev','--format','table {{.Names}}\t{{.Status}}\t{{.Ports}}') '查看开发数据库'
    return
}
& $wsl --distribution $Distro --user root --cd $PSScriptRoot --exec test -r './compose.yaml'
if ($LASTEXITCODE -ne 0) {
    throw "WSL $Distro 无法读取项目的dev/compose.yaml。请检查 WSL 中的 Windows 磁盘挂载。"
}
if ($Action -in 'start','install') {
    Invoke-Linux @('systemctl','start','docker.service') '启动 Docker 服务'
}
$config = Join-Path $PSScriptRoot '.env.local'
if (-not [IO.File]::Exists($config)) {
    if ($Action -eq 'stop') { throw '缺少 dev/.env.local，请先恢复原凭据。' }
    $vols = @(Invoke-Linux @('docker','volume','ls','--format','{{.Name}}') '查看开发数据库数据卷')
    if ('mailuo-dev_postgres-data' -in $vols) { throw '已有 PostgreSQL 数据卷，请恢复原 dev/.env.local。' }
    $buf = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($buf) } finally { $rng.Dispose() }
    $secret = [BitConverter]::ToString($buf).Replace('-','').ToLowerInvariant()
    $fh = [IO.File]::Open($config,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
    try { $bytes = [Text.Encoding]::ASCII.GetBytes("MAILUO_DEV_PG_PASSWORD=$secret`n"); $fh.Write($bytes,0,$bytes.Length) } finally { $fh.Dispose() }
}
$compose = @('docker','compose','--project-name','mailuo-dev','--env-file','.env.local','--file','compose.yaml')
switch ($Action) {
    'install' { Invoke-Linux ($compose + 'pull') '下载开发数据库镜像' $PSScriptRoot }
    'stop'    { Invoke-Linux ($compose + 'stop') '停止开发数据库' $PSScriptRoot }
    'start'   {
        foreach ($listener in @(Get-NetTCPConnection -State Listen -LocalPort 27027,5432 -ErrorAction SilentlyContinue)) {
            $proc = Get-Process -Id $listener.OwningProcess -ErrorAction SilentlyContinue
            if ($proc -and $proc.ProcessName -notin 'wslrelay','wslhost') {
                throw "Windows 端口 $($listener.LocalPort) 已由 $($proc.ProcessName) 占用，请核对其归属。"
            }
        }
        Invoke-Linux ($compose + @('up','--detach','--wait','--wait-timeout','120')) '启动开发数据库' $PSScriptRoot
        # 普通 systemd 服务不保证 WSL 在最后一个 Windows 终端退出后仍存活。
        # Docker wait 在两个容器停止后退出；锁保证重复 start 只留一个等待进程。
        Start-Process -FilePath $wsl -WindowStyle Hidden -ArgumentList @(
            '--distribution',$Distro,'--user','root','--cd','/','--exec','flock','--nonblock',
            '/run/mailuo-dev-docker-wait.lock','docker','wait','mailuo-dev-mongodb-1','mailuo-dev-postgres-1'
        )
        foreach ($dbPort in @(27027,5432)) { Wait-WindowsPort $dbPort }
        Write-Output 'Windows 连接成功：MongoDB 127.0.0.1:27027；PostgreSQL 127.0.0.1:5432。'
    }
}
