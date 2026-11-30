[CmdletBinding()]
param([switch] $ServerOnly)

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$runtime = Join-Path $root 'runtime/workstation'
$release = Get-Content -LiteralPath (Join-Path $runtime 'active-release.json') -Raw | ConvertFrom-Json
foreach ($name in @($release.server, $release.client)) {
    if ($name -notmatch '^[a-zA-Z0-9][a-zA-Z0-9_-]*$') { throw 'Invalid workstation release name.' }
}
$jar = (Get-Item -LiteralPath (Join-Path $runtime "releases/$($release.server)/workstation.jar")).FullName
$desktop = (Get-Item -LiteralPath (Join-Path $runtime "releases/$($release.client)/mailuo-workbench-desktop.exe")).FullName
$config = (Get-Item -LiteralPath (Join-Path $root 'backend/src/main/resources/application.properties')).FullName
$java = (Get-Item -LiteralPath (Join-Path $PSScriptRoot 'tools/jdk/bin/java.exe')).FullName
$lock = [Threading.Mutex]::new($false, 'Local\MailuoWorkstationStart')
$locked = $false
try {
    try { $locked = $lock.WaitOne(120000) } catch [Threading.AbandonedMutexException] { $locked = $true }
    if (-not $locked) { throw 'Another workstation startup is still running.' }
    $listener = Get-NetTCPConnection -State Listen -LocalPort 8080 -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($listener) {
        $process = Get-CimInstance Win32_Process -Filter "ProcessId=$($listener.OwningProcess)"
        if ($process.ExecutablePath -ne $java -or $process.CommandLine.IndexOf($jar, [StringComparison]::OrdinalIgnoreCase) -lt 0) {
            throw "Port 8080 belongs to another process or release (PID $($listener.OwningProcess))."
        }
        $server = Get-Process -Id $listener.OwningProcess
    } else {
        & (Join-Path $PSScriptRoot 'dev-databases.ps1') start
        $logs = New-Item -ItemType Directory -Force -Path (Join-Path $runtime 'logs')
        $prefix = Join-Path $logs.FullName ('java-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
        $configPath = $config.Replace('\', '/')
        $server = Start-Process -FilePath $java -WorkingDirectory $root -WindowStyle Hidden -PassThru `
            -ArgumentList @('-jar', ('"' + $jar + '"'), ('"--spring.config.additional-location=file:' + $configPath + '"')) `
            -RedirectStandardOutput "$prefix.log" -RedirectStandardError "$prefix.err"
    }
    $deadline = (Get-Date).AddSeconds(90)
    $healthy = $false
    do {
        if ($server.HasExited) { throw "Workstation server exited. See $runtime/logs." }
        try { $healthy = (Invoke-RestMethod 'http://127.0.0.1:8080/actuator/health' -TimeoutSec 3).status -eq 'UP' } catch { $healthy = $false }
        if (-not $healthy) { Start-Sleep -Milliseconds 400 }
    } until ($healthy -or (Get-Date) -ge $deadline)
    if (-not $healthy) { throw "Workstation did not become healthy. See $runtime/logs." }
    if (-not $ServerOnly) {
        $running = Get-Process -Name 'mailuo-workbench-desktop' -ErrorAction SilentlyContinue | Where-Object Path -eq $desktop | Select-Object -First 1
        if ($running) {
            (New-Object -ComObject WScript.Shell).AppActivate($running.Id) | Out-Null
        } else {
            Start-Process -FilePath $desktop -WorkingDirectory $root
        }
    }
    Write-Output "Workstation ready on 127.0.0.1:8080 (PID $($server.Id), server $($release.server), client $($release.client))."
} finally {
    if ($locked) { $lock.ReleaseMutex() }
    $lock.Dispose()
}
