"""复用原1.7B权重验证CUDA图推理，不启动第二个业务服务。"""
import pathlib,sys,os,contextlib,time,json
root=pathlib.Path(__file__).resolve().parent
sys.path.insert(0,str(root/'vendor'))
import qwen_worker
import torch,numpy as np,soundfile as sf
from faster_qwen3_tts import FasterQwen3TTS
text='这是服务器连续朗读的真实测试，现在验证暂停以后从原来的位置继续播放。'
report={'text':text,'package':'faster-qwen3-tts==0.3.2','weights':str(qwen_worker.ROOT/'Qwen3-TTS/1.7B-CustomVoice')}
with contextlib.redirect_stdout(sys.stderr):
    start=time.perf_counter()
    model=FasterQwen3TTS.from_pretrained(report['weights'],device='cuda',dtype=torch.bfloat16,attn_implementation='sdpa',max_seq_len=1024)
    model.warmup(prefill_len=100)
    report['startupMs']=round((time.perf_counter()-start)*1000)
    print('加速模型预热完成 '+str(report['startupMs'])+'ms',file=sys.stderr,flush=True)
    start=time.perf_counter();parts=[]
    for audio,rate,timing in model.generate_custom_voice_streaming(text=text,speaker='vivian',language='Chinese',chunk_size=8,max_new_tokens=512,do_sample=False):
        if not parts:report['firstPacketMs']=round((time.perf_counter()-start)*1000)
        parts.append(audio)
    report['elapsedMs']=round((time.perf_counter()-start)*1000)
    joined=np.concatenate(parts);report['audioMs']=round(len(joined)/rate*1000)
out=root.parents[1]/'acceptance/项目协作/2026-11-26'
sf.write(str(out/'加速朗读真实样例.wav'),joined,rate,subtype='PCM_16')
(out/'加速朗读实测.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
print(json.dumps(report,ensure_ascii=False),flush=True)
