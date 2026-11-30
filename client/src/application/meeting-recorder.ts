import { computed, onBeforeUnmount, ref } from 'vue'
import type { Meeting } from '../api/meetings'
import { errorMessage } from '../api/workstation'
import { encodeSpeechWav, speechStatus } from './speech'
import { pauseSpeechPlayback } from './speech-playback'
import { inputVocabulary, speechRecognitionContext, vocabularyWithin } from './speech-input-processing'
import { meetings } from './meetings'

interface PendingSpeech {
  id: string
  frames: Float32Array[]
  rate: number
  duration: number
  turns?: { id:string; text:string; speakerGroupId:string|null; speaker:string }[]
}

export function useMeetingRecorder(meeting: () => Meeting, saved: (value: Meeting) => void) {
  const recording = ref(false), opening = ref(false), stopping = ref(false), processing = ref(false)
  const queued = ref(0), error = ref(''), deviceNotice = ref('')
  const pending: PendingSpeech[] = []
  const queuedSeconds = ref(0)
  const queueFull = computed(()=>queuedSeconds.value >= 60)
  let epoch = 0, alive = true, stream: MediaStream | undefined, context: AudioContext | undefined
  let node: AudioWorkletNode | undefined, frames: Float32Array[] = [], count = 0, quiet = 0, voiced = false
  let stopped: (() => void) | undefined, closing: Promise<void> | undefined

  let recognitionStarted = false
  async function waitForRecognition() {
    if (recognitionStarted) return
    const until = Date.now() + 155_000
    while (alive) {
      const { recognition } = await speechStatus('server')
      if (!alive) return
      if (recognition.state !== 'warming') {
        recognitionStarted = true
        if (deviceNotice.value === warmingNotice) deviceNotice.value = ''
        return
      }
      deviceNotice.value = warmingNotice
      if (Date.now() >= until) throw new Error('离线识别仍在预热，当前录音已保留')
      await new Promise(resolve => setTimeout(resolve, 1200))
    }
  }
  const warmingNotice = '离线识别正在预热，已录发言会在就绪后自动转写。'

  async function processQueue() {
    if (processing.value || !alive) return
    processing.value = true
    error.value = ''
    const id = meeting().id
    try {
      while (alive && pending.length) {
        const item = pending[0]
        if (!item.turns) {
          const current = meeting()
          const contextText = [current.topic, ...current.agenda, ...current.segments.slice(-2).map(s=>s.text)].join('\n')
          const pack = await vocabularyWithin(inputVocabulary(current.topic, 'meeting:'+id, true))
          if (!alive) return
          await waitForRecognition()
          if (!alive) return
          const result = await meetings.transcribe(id, {
            chunkId:item.id, audio:encodeSpeechWav(item.frames,item.rate),
            context:speechRecognitionContext(contextText,pack.words) || ''
          })
          if (!alive) return
          item.turns = result.segments.filter(s=>s.text.trim()).map((turn,index)=>({
            id:item.id+'-'+index, text:turn.text.trim(), speakerGroupId:turn.speakerGroupId,
            speaker:turn.speakerGroupId ? '匿名发言' : '声音待区分'
          }))
          item.frames = []
        }
        // Keep each turn and its id until the server acknowledges the append.
        while (alive && item.turns.length) {
          const updated = await meetings.append(id, item.turns[0])
          if (!alive) return
          saved(updated)
          item.turns.shift()
        }
        queuedSeconds.value = Math.max(0,queuedSeconds.value-item.duration)
        pending.shift()
        queued.value = pending.length
      }
    } catch (failure) {
      if (alive) {
        recognitionStarted = false
        error.value = errorMessage(failure)
        void stop()
      }
    } finally { processing.value = false }
  }

  function flush(rate: number) {
    if (voiced && count) {
      pending.push({id:crypto.randomUUID(), frames, rate, duration:count/rate})
      queuedSeconds.value+=count/rate
      queued.value = pending.length
      if (!error.value) void processQueue()
    }
    frames = []; count = 0; quiet = 0; voiced = false
  }
  function capture(frame: Float32Array, rate: number) {
    let energy = 0
    for (const sample of frame) energy += sample * sample
    const speech = Math.sqrt(energy / frame.length) >= 0.006
    frames.push(frame); count += frame.length
    voiced ||= speech
    quiet = speech ? 0 : quiet + frame.length
    if (!voiced && count > rate * 0.25) { count -= frames.shift()!.length; return }
    if (voiced && (count >= rate * 10 || (count >= rate * 3 && quiet >= rate * 0.55))) {
      flush(rate)
      if (queueFull.value) {
        deviceNotice.value = '识别正在排队，录音已暂停。处理完成后可继续录音。'
        void stop()
      }
    }
  }
  function releaseMicrophone() {
    const media = stream
    stream = undefined
    for (const track of media?.getTracks() ?? []) {
      track.onended = null
      track.stop()
    }
  }
  function releaseGraph() {
    if (node) {
      node.port.onmessage = null
      node.port.close()
      node.disconnect()
      node = undefined
    }
    if (context && context.state !== 'closed') void context.close().catch(()=>{})
    context = undefined
  }
  function stop(): Promise<void> {
    if (closing) return closing
    if (!recording.value) return Promise.resolve()
    const active = node, rate = context!.sampleRate
    // Stop the device in the click handler. Audio frames already posted on the
    // worklet port still precede its acknowledgement and belong to this take.
    stopping.value = true
    recording.value = false
    releaseMicrophone()
    closing = (async () => {
      try {
        if (active) await new Promise<void>(resolve => {
          const timer = setTimeout(resolve, 300)
          stopped = () => { clearTimeout(timer); resolve() }
          try { active.port.postMessage('stop') } catch { stopped() }
        })
        if (alive) flush(rate)
      } finally {
        epoch++
        releaseGraph()
        stopped = undefined
        stopping.value = false
      }
    })().finally(()=>{closing = undefined})
    return closing
  }
  async function start() {
    if (!alive || recording.value || opening.value || stopping.value || error.value || queueFull.value) return
    opening.value = true; deviceNotice.value = ''
    pauseSpeechPlayback()
    const token = ++epoch
    try {
      const ctx = new AudioContext()
      context = ctx
      await ctx.resume()
      await ctx.audioWorklet.addModule('/speech-capture.worklet.js')
      if (token !== epoch) return
      // WebRTC call processing can suppress a quiet participant in a shared room.
      const media = await navigator.mediaDevices.getUserMedia({audio:{
        channelCount:1, sampleRate:{ideal:16000}, echoCancellation:false, noiseSuppression:false, autoGainControl:false
      }})
      if (token !== epoch) { media.getTracks().forEach(t=>t.stop()); return }
      stream = media
      node = new AudioWorkletNode(ctx,'mailuo-speech-capture')
      node.port.onmessage = event => {
        if (token !== epoch) return
        if (event.data.stopped) stopped?.()
        else if (event.data.frame) capture(event.data.frame,ctx.sampleRate)
      }
      const gain = ctx.createGain(); gain.gain.value = 0
      ctx.createMediaStreamSource(media).connect(node).connect(gain).connect(ctx.destination)
      for (const track of media.getAudioTracks()) track.onended = () => {
        if (alive && recording.value) { deviceNotice.value = '麦克风已断开，重新连接后可继续。'; void stop() }
      }
      recording.value = true
    } catch (failure) {
      if (alive) deviceNotice.value = failure instanceof DOMException && failure.name === 'NotAllowedError'
        ? '请允许桌面工作台使用麦克风后重试。' : '无法打开麦克风，请检查输入设备后重试。'
      releaseMicrophone(); releaseGraph()
    } finally { opening.value = false }
  }
  onBeforeUnmount(() => {
    alive = false; epoch++; stopped?.(); releaseMicrophone(); releaseGraph(); frames = []; pending.length = 0
  })
  const active = computed(()=>recording.value || opening.value || stopping.value || processing.value || queued.value > 0)
  return {recording, opening, stopping, processing, queued, queueFull, error, deviceNotice, active, start, stop, retry:processQueue}
}
