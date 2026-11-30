"""只读核验现有权重，不下载、不迁移、不修改应用配置。"""
import hashlib
import json
import os
from pathlib import Path
root = Path("E:/AI/models" if os.name == "nt" else "/mnt/e/AI/models")
files = {
    "Mailuo/speech/speaker-verification/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx": "aa3cfc16963a10586a9393f5035d6d6b57e98d358b347f80c2a30bf4f00ceba2",
    "Mailuo/speech/speaker-verification/pyannote-segmentation-3.0-fp32.onnx": "220ad67ca923bef2fa91f2390c786097bf305bceb5e261d4af67b38e938e1079",
    "Qwen3-TTS/1.7B-CustomVoice/model.safetensors": "38b1d5971bdbd982b561cccec982669a53b0537c3cf5e9bd4778ed07bb2f5137",
    "Qwen3-TTS/1.7B-CustomVoice/speech_tokenizer/model.safetensors": "836b7b357f5ea43e889936a3709af68dfe3751881acefe4ecf0dbd30ba571258",
    "Qwen3-4B-Instruct-2507/GGUF/Qwen3-4B-Instruct-2507-Q4_K_M.gguf": "3605803b982cb64aead44f6c1b2ae36e3acdb41d8e46c8a94c6533bc4c67e597",
}
asr = root / "Mailuo/speech/Qwen3-ASR-0.6B"
for entry in json.loads((asr / "下载校验.json").read_text(encoding="utf-8"))["checks"]:
    files["Mailuo/speech/Qwen3-ASR-0.6B/" + entry["file"]] = entry["sha256"]
for name, expected in files.items():
    with (root / name).open("rb") as stream:
        actual = hashlib.file_digest(stream, "sha256").hexdigest()
    if actual != expected: raise RuntimeError("权重校验失败：" + name)
    print(name, actual)
print("全部权重校验通过")
