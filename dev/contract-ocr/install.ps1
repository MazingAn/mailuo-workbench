param(
    [string]$RuntimeRoot = 'E:/AI/tools/mailuo-contract-ocr',
    [string]$ModelRoot = 'E:/AI/models/Mailuo/ocr/pp-ocrv5-server',
    [ValidateSet('cpu', 'cuda')][string]$Device = 'cpu'
)

$ErrorActionPreference = 'Stop'
$baseUrl = 'https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0/onnx/PP-OCRv5'
$models = @{
    'det/ch_PP-OCRv5_det_server.onnx' = '0f8846b1d4bba223a2a2f9d9b44022fbc22cc019051a602b41a7fda9667e4cad'
    'rec/ch_PP-OCRv5_rec_server.onnx' = 'e09385400eaaaef34ceff54aeb7c4f0f1fe014c27fa8b9905d4709b65746562a'
    'cls/ch_PP-LCNet_x1_0_textline_ori_cls_server.onnx' = '7d3c02ef6c7da8ae08b4347cc7695b2081aae68c325d64375724ecf39c99e743'
}

New-Item -ItemType Directory -Path $ModelRoot -Force | Out-Null
foreach ($entry in $models.GetEnumerator()) {
    $name = Split-Path -Leaf $entry.Key
    $target = Join-Path $ModelRoot $name
    if (Test-Path -LiteralPath $target) {
        if ((Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash -ne $entry.Value) {
            throw "已存在的 OCR 权重校验失败：$target"
        }
        continue
    }
    $partial = "$target.part"
    if (!(Test-Path -LiteralPath $partial) -or (Get-FileHash -LiteralPath $partial -Algorithm SHA256).Hash -ne $entry.Value) {
        & curl.exe --fail --location --retry 2 --continue-at - --silent --show-error --output $partial "$baseUrl/$($entry.Key)"
        if ($LASTEXITCODE -ne 0) { throw "OCR 权重下载失败：$name" }
        if ((Get-FileHash -LiteralPath $partial -Algorithm SHA256).Hash -ne $entry.Value) {
            throw "下载的 OCR 权重校验失败：$name"
        }
    }
    Move-Item -LiteralPath $partial -Destination $target
}

$venv = Join-Path $RuntimeRoot $(if ($Device -eq 'cuda') { 'venv-cuda' } else { 'venv' })
$python = Join-Path $venv 'Scripts/python.exe'
if (!(Test-Path -LiteralPath $python)) {
    & py -3.12 -m venv $venv
    if ($LASTEXITCODE -ne 0) { throw '无法创建合同 OCR 的 Python 环境' }
}
$runtime = if ($Device -eq 'cuda') { 'onnxruntime-gpu[cuda,cudnn]==1.32.0' } else { 'onnxruntime==1.32.0' }
& $python -m pip --disable-pip-version-check install 'rapidocr==3.10.0' $runtime
if ($LASTEXITCODE -ne 0) { throw '无法安装合同 OCR 运行依赖' }

# RapidOCR 的通用 wheel 自带其他默认权重。本工作站仅使用上面校验并安装的权重。
$bundled = Join-Path $venv 'Lib/site-packages/rapidocr/models'
$bundledChecksums = @{
    'PP-OCRv6_det_small.onnx' = '090F04ABCD9D9A7498BC4EBF677E4CB9BDCE1FE4197DDB7E529F1EF44E1FF94F'
    'PP-OCRv6_rec_small.onnx' = '6F327246B50388F3C176AE304BD95767EA6DC0C9AE92153EF8CBE210B3C14884'
    'ch_ppocr_mobile_v2.0_cls_mobile.onnx' = 'E47ACEDF663230F8863FF1AB0E64DD2D82B838FCEB5957146DAB185A89D6215C'
}
foreach ($entry in $bundledChecksums.GetEnumerator()) {
    $file = Join-Path $bundled $entry.Key
    if ((Test-Path -LiteralPath $file -PathType Leaf) -and (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -eq $entry.Value) {
        Remove-Item -LiteralPath $file
    }
}
