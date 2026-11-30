param([string]$Pdf, [switch]$ContractOnly)
$ErrorActionPreference = 'Stop'
$clientRoot = (Resolve-Path (Join-Path $PSScriptRoot '../../..')).Path
$report = 'E:/mailuo-workbench/target/surefire-reports/TEST-mailuo.workbench.business.contracts.ContractManagementMongoTests.xml'
if (-not (Test-Path -LiteralPath $report)) { throw '缺少 Java 已编译测试类路径，请先完成后端合同模块构建。' }
[xml]$result = Get-Content -LiteralPath $report -Raw
$classPaths = ($result.testsuite.properties.property | Where-Object { $_.name -eq 'java.class.path' }).value -split ';' |
    Where-Object { $_ -match '[/\\]classes$|jackson' }
$env:MAILUO_FIXTURE_CP = $classPaths -join ';'
$env:MAILUO_FIXTURE_JAVA = 'E:/mailuo-workbench/dev/tools/jdk/bin/java.exe'
if ($Pdf) { $env:MAILUO_UI_PDF = (Resolve-Path -LiteralPath $Pdf).Path }
Push-Location -LiteralPath $clientRoot
try {
    & node './design-review/2026-11-24/checks/presentation.mjs'
    if ($LASTEXITCODE -ne 0) { throw '显示计算检查失败。' }
    if ($ContractOnly) { & node './design-review/2026-11-24/checks/workspace-ui.mjs' --contract-only }
    else { & node './design-review/2026-11-24/checks/workspace-ui.mjs' }
    if ($LASTEXITCODE -ne 0) { throw '界面回归检查失败。' }
} finally {
    Pop-Location
    Remove-Item Env:MAILUO_FIXTURE_CP -ErrorAction SilentlyContinue
    Remove-Item Env:MAILUO_FIXTURE_JAVA -ErrorAction SilentlyContinue
    if ($Pdf) { Remove-Item Env:MAILUO_UI_PDF -ErrorAction SilentlyContinue }
}
