"""显式下载并校验模型；运行时只允许读取本地文件，不联网补权重。"""
import hashlib
import json
import os
import pathlib

os.environ.setdefault("HF_HOME", "/mnt/e/AI/cache/huggingface" if os.name != "nt" else "E:/AI/cache/huggingface")
from huggingface_hub import HfApi, hf_hub_download

repo = "Qwen/Qwen3-ASR-0.6B"
root = pathlib.Path("/mnt/e/AI/models/Mailuo/speech/Qwen3-ASR-0.6B" if os.name != "nt" else "E:/AI/models/Mailuo/speech/Qwen3-ASR-0.6B")
info = HfApi().model_info(repo, files_metadata=True)
checks = []
for entry in info.siblings:
    name = entry.rfilename
    if not name.endswith((".json", ".txt", ".safetensors")) or name.startswith("."):
        continue
    file = pathlib.Path(hf_hub_download(repo, name, revision=info.sha, local_dir=root))
    digest = hashlib.file_digest(file.open("rb"), "sha256").hexdigest()
    expected = entry.lfs.sha256 if entry.lfs else None
    if expected and digest != expected:
        raise RuntimeError(f"模型校验失败：{name}")
    checks.append(dict(file=name, bytes=file.stat().st_size, sha256=digest, upstream_match=digest == expected if expected else None))
    print(name, file.stat().st_size, flush=True)
(root / "下载校验.json").write_text(json.dumps(dict(repository=repo, revision=info.sha, checks=checks), ensure_ascii=False, indent=2), encoding="utf-8")
print("下载与校验完成", info.sha, flush=True)
