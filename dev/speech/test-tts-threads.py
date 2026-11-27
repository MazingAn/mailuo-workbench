"""同一语音源码及既有权重的有界线程对比；不改共享环境、不下载模型。"""
import os
os.environ['MAILUO_SPEECH_DEVICE'] = 'cuda:0'
import contextlib
import json
import pathlib
import sys
import time
import qwen_worker as worker
import torch

text = '这是服务器连续朗读的真实测试，现在验证暂停以后从原来的位置继续播放。'
report = {'text': text, 'samples': [], 'realGpu': True}
with contextlib.redirect_stdout(sys.stderr):
    worker.synthesize({'text': '语音已就绪。'})
for threads in (8, 1, 4, 2):
    os.environ['MAILUO_SPEECH_THREADS'] = str(threads)
    torch.manual_seed(260); torch.cuda.manual_seed_all(260)
    torch.cuda.synchronize(); started = time.perf_counter()
    with contextlib.redirect_stdout(sys.stderr):
        result = worker.synthesize({'text': text})
    torch.cuda.synchronize()
    sample = {'threads': threads, 'elapsedMs': round((time.perf_counter()-started)*1000), 'inferenceMs': result['inferenceMs'], 'audioMs': result['audioMs']}
    report['samples'].append(sample); print(json.dumps(sample), flush=True)
out = pathlib.Path(__file__).resolve().parents[2] / 'acceptance/项目协作/2026-11-26/朗读线程实测.json'
out.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
