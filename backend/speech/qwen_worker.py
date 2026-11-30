"""离线技术进程：JSONL 输入输出，常驻千问模型，无业务写入、无云服务。"""
import base64
import contextlib
import io
import json
import os
import pathlib
import sys
import time
import queue
import threading
import collections
import re
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / 'vendor'))

os.environ["HF_HUB_OFFLINE"] = "1"
os.environ["TRANSFORMERS_OFFLINE"] = "1"
os.environ.setdefault("HF_HOME", "/mnt/e/AI/cache/huggingface" if os.name != "nt" else "E:/AI/cache/huggingface")
ROOT = pathlib.Path(os.environ.get("MAILUO_MODEL_ROOT", "/mnt/e/AI/models" if os.name != "nt" else "E:/AI/models"))
DEVICE = os.environ.get("MAILUO_SPEECH_DEVICE", "cpu")
if DEVICE not in ("cpu", "cuda:0", "auto"):
    raise ValueError("设备只支持 cpu、cuda:0 或 auto")
models = {}
tts_backend = 'reference'
jobs = {}
live_texts = {}
jobs_lock = threading.Lock()
cancelled_ids = collections.OrderedDict()
protocol_output = sys.stdout
from voice_profile import resolve_voice
# 固定音色和种子不等于禁用采样：全贪心曾把真实短句退化成近50秒拖长音。
# 保留上游采样配置，复听复用PCM；不以截断正文掩盖生成异常。


def emit(frame):
    protocol_output.write(json.dumps(frame, ensure_ascii=False) + '\n')
    protocol_output.flush()


class Cancelled(Exception):
    pass


def check_cancel(request):
    event = request.get('_cancel')
    if event is not None and event.is_set():
        raise Cancelled()


def dependencies():
    global DEVICE
    import torch
    if DEVICE == "auto":
        DEVICE = "cuda:0" if torch.cuda.is_available() else "cpu"
    torch.set_num_threads(int(os.environ.get("MAILUO_SPEECH_THREADS", "8")))
    return torch


def decode_recording(request):
    import numpy as np
    import soundfile as sf
    raw = base64.b64decode(request["audio"], validate=True)
    if raw[:4] != b"RIFF" or raw[8:12] != b"WAVE":
        raise ValueError("录音必须是PCM WAV格式")
    with sf.SoundFile(io.BytesIO(raw)) as source:
        if source.channels != 1 or source.samplerate != 16000 or not 0 < source.frames <= 16000 * 45:
            raise ValueError("请使用不超过45秒的16kHz单声道录音")
        rate = source.samplerate
        audio = source.read(frames=16000 * 45 + 1, dtype="float32")
    if not np.isfinite(audio).all():
        raise ValueError("录音采样无效")
    return audio, rate


def recognize(request):
    import numpy as np
    audio, rate = decode_recording(request)
    if float(np.max(np.abs(audio))) < 0.001:
        return dict(text="", segments=[], silent=True, model="Qwen3-ASR-0.6B")
    model = asr_model()
    started = time.perf_counter()
    result = model.transcribe(audio=(audio, rate), language="Chinese", context=str(request.get('context') or '')[-600:])
    text = result[0].text.strip()
    return dict(text=text, model="Qwen3-ASR-0.6B", inferenceMs=round((time.perf_counter()-started)*1000),
                audioMs=round(len(audio)/rate*1000), silent=False,
                segments=[dict(startMs=0, endMs=round(len(audio)/rate*1000), text=text, timing="utterance")])


def asr_model():
    torch = dependencies()
    if "asr" not in models:
        from qwen_asr import Qwen3ASRModel
        models["asr"] = Qwen3ASRModel.from_pretrained(
            str(ROOT / "Mailuo/speech/Qwen3-ASR-0.6B"),
            dtype=torch.float32 if DEVICE == "cpu" else torch.bfloat16,
            device_map=DEVICE, attn_implementation="sdpa", max_inference_batch_size=1,
            max_new_tokens=512,
        )
    return models["asr"]


def tts_model():
    global tts_backend
    torch = dependencies()
    if "tts" not in models:
        if DEVICE.startswith('cuda'):
            from faster_qwen3_tts import FasterQwen3TTS
            model = FasterQwen3TTS.from_pretrained(str(ROOT / 'Qwen3-TTS/1.7B-CustomVoice'),device='cuda',dtype=torch.bfloat16,attn_implementation='sdpa',max_seq_len=16384)
            model.warmup(prefill_len=100)
            models['tts'] = model
            tts_backend = 'cuda-graph'
        else:
            from qwen_tts import Qwen3TTSModel
            models["tts"] = Qwen3TTSModel.from_pretrained(
                str(ROOT / "Qwen3-TTS/1.7B-CustomVoice"), device_map=DEVICE,
                dtype=torch.float32, attn_implementation="sdpa",
            )
    return models['tts']


def synthesize(request):
    import soundfile as sf
    text = request["text"].strip()
    if not text or len(text) > 500:
        raise ValueError("每次朗读请输入1至500字")
    check_cancel(request)
    voice = resolve_voice(request)
    model = tts_model()
    check_cancel(request)
    # 本机安装的Qwen包装层未把stopping_criteria传到talker；在每个推理步检查取消。
    # hook仅绑定本次请求，取消后卸载，保留已加载权重，不修改第三方包。
    started = time.perf_counter()
    dependencies().manual_seed(42)
    if tts_backend == 'cuda-graph':
        import numpy as np
        parts = []
        generation = model.generate_custom_voice_streaming(text=text,language='Chinese',speaker=voice['speaker'],instruct=voice['instruction'],chunk_size=8,max_new_tokens=2048,do_sample=True,temperature=0.9,top_k=50,top_p=1.0)
        try:
            for part, rate, _ in generation:
                check_cancel(request)
                parts.append(part)
        finally:
            generation.close()
        check_cancel(request)
        wavs = [np.concatenate(parts)]
    else:
        handle = model.model.talker.register_forward_pre_hook(lambda *_: check_cancel(request))
        try:
            wavs, rate = model.generate_custom_voice(text=text, language="Chinese", speaker=voice['speaker'], instruct=voice['instruction'], max_new_tokens=2048, do_sample=True, subtalker_dosample=True, temperature=0.9)
            check_cancel(request)
        finally:
            handle.remove()
    from speech_pcm import SpeechPauses
    audio = SpeechPauses(rate).feed(wavs[0], final=True)
    buffer = io.BytesIO()
    sf.write(buffer, audio, rate, format="WAV", subtype="PCM_16")
    return dict(audio=base64.b64encode(buffer.getvalue()).decode("ascii"), sampleRate=rate,
                model="Qwen3-TTS-12Hz-1.7B-CustomVoice", audioMs=round(len(audio)/rate*1000),
                inferenceMs=round((time.perf_counter()-started)*1000),backend=tts_backend,voiceProfile=voice['id'],voice=voice)


def speech_paragraphs(text):
    # 仅长回复超过模型上下文才分段，短回复始终一次生成；不再按24/40/80字换声重启。
    while len(text) > 400:
        ends = [match.end() for match in re.finditer(r'[。！？；\n]', text[:400]) if match.end() >= 200]
        end = ends[-1] if ends else 400
        yield text[:end]
        text = text[end:]
    if text.strip():
        yield text


def synthesize_stream(request):
    import numpy as np
    text = str(request.get('text') or '').strip()
    if not text or len(text) > 5000:
        raise ValueError('连续朗读请输入1至5000字')
    check_cancel(request)
    voice = resolve_voice(request)
    model = tts_model()
    sequence, samples, first_ms, started = 0, 0, None, time.perf_counter()
    live = request.get('_live')
    profile = voice['id']
    if live:
        if tts_backend != 'cuda-graph':
            raise ValueError('双向连续朗读需要服务器CUDA引擎')
        # 此帧确认工作进程已登记任务，调用方才能无竞态地追加文字。
        emit(dict(ok=True, done=False, ready=True,voiceProfile=profile,voice=voice))
    from speech_pcm import SpeechPauses
    pauses = None

    def output(audio, rate):
        nonlocal sequence, samples, first_ms
        if not len(audio):
            return
        if first_ms is None:
            first_ms = round((time.perf_counter()-started)*1000)
        pcm = (np.clip(audio,-1,1)*32767).astype('<i2').tobytes()
        emit(dict(ok=True,done=False,pcm=base64.b64encode(pcm).decode('ascii'),sequence=sequence,sampleRate=rate,voiceProfile=profile))
        sequence += 1
        samples += len(audio)
    generations = 0
    for paragraph in ([text] if live else speech_paragraphs(text)):
        generations += 1
        check_cancel(request)
        dependencies().manual_seed(42)
        if live:
            from live_speech import generate
            generation = ((audio, rate, {}) for audio, rate in generate(model, live, voice))
        elif tts_backend == 'cuda-graph':
            generation = model.generate_custom_voice_streaming(text=paragraph,language='Chinese',speaker=voice['speaker'],instruct=voice['instruction'],chunk_size=8,max_new_tokens=2048,do_sample=True,temperature=0.9,top_k=50,top_p=1.0)
        else:
            # CPU路线也保持同一任务/音色/播放器，只在CPU无法逐帧解码时等待该自然段。
            def reference():
                handle = model.model.talker.register_forward_pre_hook(lambda *_: check_cancel(request))
                try:
                    wavs, rate = model.generate_custom_voice(text=paragraph,language='Chinese',speaker=voice['speaker'],instruct=voice['instruction'],max_new_tokens=2048,do_sample=True,subtalker_dosample=True,temperature=0.9)
                    yield wavs[0], rate, {}
                finally:
                    handle.remove()
            generation = reference()
        try:
            for audio, rate, _ in generation:
                check_cancel(request)
                audio = np.asarray(audio).reshape(-1)
                if not len(audio):
                    continue
                if not np.isfinite(audio).all():
                    raise ValueError('语音采样无效')
                if pauses is None:
                    pauses = SpeechPauses(rate)
                output(pauses.feed(audio), rate)
        except InterruptedError:
            check_cancel(request)
            raise
        finally:
            generation.close()
    check_cancel(request)
    if pauses is not None:
        output(pauses.feed([], final=True), rate)
    return dict(done=True,frames=sequence,samples=samples,sampleRate=rate,voiceProfile=profile,voice=voice,
                generationSessions=generations,textComplete=live.complete if live else True,textCharacters=len(live.text) if live else len(text),
                audioMs=round(samples/rate*1000),pauseRemovedMs=round(pauses.removed/rate*1000) if pauses else 0,firstFrameMs=first_ms,inferenceMs=round((time.perf_counter()-started)*1000),backend=tts_backend,model='Qwen3-TTS-12Hz-1.7B-CustomVoice')


def dispatch(request):
    started = time.perf_counter()
    operation = request.get("operation")
    with contextlib.redirect_stdout(sys.stderr):
        if operation == "recognize":
            result = recognize(request)
        elif operation == "recognize-meeting":
            from meeting_diarization import MeetingDiarization
            audio, rate = decode_recording(request)
            if 'meeting' not in models:
                models['meeting'] = MeetingDiarization(ROOT / 'Mailuo/speech/speaker-verification')
            context = str(request.get('context') or '')[-600:]
            def transcribe(part):
                return asr_model().transcribe(audio=(part, rate), language='Chinese', context=context)[0].text
            result = models['meeting'].transcribe(request['scope'], request['chunkId'], audio,
                                                  transcribe, lambda: check_cancel(request))
        elif operation == "synthesize":
            result = synthesize(request)
        elif operation in ("synthesize-stream", "synthesize-live"):
            result = synthesize_stream(request)
        elif operation == "health":
            torch = dependencies()
            result = dict(device=DEVICE, cudaAvailable=torch.cuda.is_available(), resident=list(models), offline=True)
        elif operation == "warmup":
            asr_model()
            result = dict(model="Qwen3-ASR-0.6B", ready=True)
        elif operation == "warmup-tts":
            warmed = synthesize(dict(request, text='语音已就绪。'))
            result = dict(model=warmed['model'], ready=True, resident=list(models))
        else:
            raise ValueError("不支持的语音操作")
    return dict(**result, elapsedMs=round((time.perf_counter()-started)*1000)) if operation == "health" else dict(**result, device=DEVICE, elapsedMs=round((time.perf_counter()-started)*1000))


if __name__ == "__main__":
    pending = queue.Queue(maxsize=8)

    def read_requests():
        try:
            for line in sys.stdin:
                try:
                    if len(line) > 4_000_000:
                        raise ValueError('语音请求过大')
                    request = json.loads(line)
                    key = request.get('requestId')
                    with jobs_lock:
                        if request.get('operation') in ('append-speech', 'finish-speech'):
                            live = live_texts.get(key)
                            if live is not None:
                                try:
                                    live.update(str(request.get('text') or ''), request['operation'] == 'finish-speech')
                                except ValueError:
                                    live.cancel.set()
                            continue
                        if request.get('operation') == 'cancel':
                            if key in jobs:
                                jobs[key].set()
                            elif key:
                                cancelled_ids[key] = True
                                if len(cancelled_ids) > 256:
                                    cancelled_ids.popitem(last=False)
                            continue  # 取消不产生第二行响应，原请求返回cancelled。
                        event = threading.Event()
                        if cancelled_ids.pop(key, False):
                            event.set()
                        if key:
                            jobs[key] = event
                        if request.get('operation') == 'synthesize-live':
                            from live_speech import LiveText
                            request['_live'] = LiveText(str(request.get('text') or ''), event)
                            live_texts[key] = request['_live']
                    request['_cancel'] = event
                    pending.put(request)
                except Exception:
                    pending.put(None)
        finally:
            with jobs_lock:
                for event in jobs.values():
                    event.set()
            pending.put(False)

    threading.Thread(target=read_requests, name='speech-control', daemon=True).start()
    while True:
        request = pending.get()
        if request is False:
            break
        try:
            if request is None:
                raise ValueError('语音协议无效')
            if request.get('operation') != 'health':
                check_cancel(request)
            response = dict(ok=True, **dispatch(request))
        except Cancelled:
            response = dict(ok=True, cancelled=True, device=DEVICE, resident=list(models))
        except Exception as error:
            print(f"speech worker: {type(error).__name__}: {error}", file=sys.stderr, flush=True)
            response = dict(ok=False, error="语音处理失败，请检查本地模型和语音运行环境")
        response["ok"] = "error" not in response
        response['workerPid'] = os.getpid()
        if request and request.get('operation') in ('synthesize-stream','synthesize-live'):
            response['done'] = True
        emit(response)
        if request and request.get('requestId'):
            with jobs_lock:
                jobs.pop(request['requestId'], None)
                live_texts.pop(request['requestId'], None)
