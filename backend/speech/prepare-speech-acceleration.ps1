$ErrorActionPreference='Stop'
# 固定与现有transformers4.57匹配的包；不更新共享虚拟环境或下载权重。
$speechPackageFolder=Join-Path $PSScriptRoot 'packages'
New-Item -ItemType Directory -Path $speechPackageFolder -Force | Out-Null
$speechWheel=Join-Path $speechPackageFolder 'faster_qwen3_tts-0.3.2-py3-none-any.whl'
if(-not(Test-Path -LiteralPath $speechWheel)){
  Invoke-WebRequest 'https://files.pythonhosted.org/packages/ea/c7/49525c63af1644d6706d415c61558c8013c675fbd5ef50bc5e4b7c2641dc/faster_qwen3_tts-0.3.2-py3-none-any.whl' -OutFile $speechWheel
}
if((Get-FileHash -LiteralPath $speechWheel -Algorithm SHA256).Hash.ToLowerInvariant() -ne 'b17b2839d56cb178f5c382d85214ae62852b5728830bfeda066e6a15c832a364'){throw '语音加速包SHA-256校验失败'}
wsl.exe --cd / -e /mnt/e/AI/tools/mailuo-speech/tts-venv/bin/python -m pip install --no-index --no-deps --upgrade --target /mnt/e/mailuo-workbench/backend/speech/vendor /mnt/e/mailuo-workbench/backend/speech/packages/faster_qwen3_tts-0.3.2-py3-none-any.whl
if($LASTEXITCODE -ne 0){throw '语音加速包安装失败'}
