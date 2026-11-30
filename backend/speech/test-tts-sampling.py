"""同权重的采样策略实测；不修改应用配置。"""
import os
os.environ['MAILUO_SPEECH_DEVICE']='cuda:0'
import contextlib,json,pathlib,sys,time
import qwen_worker as worker
import torch,soundfile as sf
out=pathlib.Path(__file__).resolve().parents[2]/'acceptance/项目协作/2026-11-26'
text='这是服务器连续朗读的真实测试，现在验证暂停以后从原来的位置继续播放。'
with contextlib.redirect_stdout(sys.stderr):
    model=worker.tts_model()
    worker.synthesize({'text':'语音已就绪。'})
report={'text':text,'samples':[]}
for name,main,sub in [('默认',True,True),('子码本贪心',True,False),('全贪心',False,False)]:
    torch.manual_seed(260);torch.cuda.manual_seed_all(260);torch.cuda.synchronize();start=time.perf_counter()
    with contextlib.redirect_stdout(sys.stderr):
        wavs,rate=model.generate_custom_voice(text=text,language='Chinese',speaker='Vivian',max_new_tokens=2048,do_sample=main,subtalker_dosample=sub)
    torch.cuda.synchronize();item={'mode':name,'elapsedMs':round((time.perf_counter()-start)*1000),'audioMs':round(len(wavs[0])/rate*1000)}
    sf.write(str(out/('朗读采样-'+name+'.wav')),wavs[0],rate,subtype='PCM_16')
    report['samples'].append(item);print(json.dumps(item,ensure_ascii=False),flush=True)
(out/'朗读采样实测.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
