"""真实离线推理测量，不连接任何业务数据库。下载公开样例仅在准备阶段进行。"""
import base64
import importlib.util
import io
import json
import pathlib
import sys
import time
import urllib.request

ROOT = pathlib.Path(__file__).parent
OUT = ROOT.parent.parent / "acceptance/离线语音/2026-11-24"
OUT.mkdir(parents=True, exist_ok=True)
spec = importlib.util.spec_from_file_location("worker", ROOT / "qwen_worker.py")
worker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(worker)
device = worker.DEVICE.replace(":", "-")

import numpy as np
import soundfile as sf
from scipy.signal import resample_poly

sample = OUT / "官方中文样例.wav"
if not sample.exists():
    urllib.request.urlretrieve("https://qianwen-res.oss-cn-beijing.aliyuncs.com/Qwen3-ASR-Repo/asr_zh.wav", sample)

def audio(path):
    values, rate = sf.read(path, dtype="float32")
    if values.ndim == 2: values = values.mean(axis=1)
    values = resample_poly(values, 16000, rate)
    stream = io.BytesIO()
    sf.write(stream, values, 16000, format="WAV", subtype="PCM_16")
    return base64.b64encode(stream.getvalue()).decode("ascii")

def save(name, result):
    if "audio" in result:
        (OUT / f"{name}-{device}.wav").write_bytes(base64.b64decode(result.pop("audio")))
    (OUT / f"{name}-{device}.json").write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    print(name, json.dumps(result, ensure_ascii=False), flush=True)

if "--batch-tts" in sys.argv:
    worker.synthesize(dict(text="请核对验收日期。"))
    import torch
    torch.cuda.reset_peak_memory_stats()
    started = time.perf_counter()
    wavs, rate = worker.models["tts"].generate_custom_voice(text=["请核对验收日期。"]*5,
        language=["Chinese"]*5, speaker=["Vivian"]*5, max_new_tokens=256)
    elapsed = round((time.perf_counter()-started)*1000)
    for index, wave in enumerate(wavs): sf.write(OUT / f"并发朗读{index+1}-{device}.wav", wave, rate)
    save("五路合成批次", dict(elapsedMs=elapsed, generatedMs=[round(len(wave)/rate*1000) for wave in wavs],
        gpuPeakAllocatedMiB=round(torch.cuda.max_memory_allocated()/1024**2),
        note="模型批处理能力测量，不等于Java入口已支持五路同时生成"))
elif "--tts" in sys.argv:
    for i in range(2):
        save(f"朗读{i+1}", worker.dispatch(dict(operation="synthesize", text="请核对验收日期。")))
elif "--contract" in sys.argv:
    text = "合同总额一百万元，验收后支付百分之六十五，百分之五作为质保金。质保期六年。实际验收日期是二零二六年三月一日。"
    save("合同语音", worker.dispatch(dict(operation="synthesize", text=text)))
else:
    for i in range(3):
        save(f"识别{i+1}", worker.dispatch(dict(operation="recognize", audio=audio(sample))))
    contract = OUT / "合同语音-cuda-0.wav"
    if contract.exists(): save("合同识别", worker.dispatch(dict(operation="recognize", audio=audio(contract))))
