class SpeechCapture extends AudioWorkletProcessor {
  constructor() { super(); this.active = true; this.port.onmessage = () => { this.active = false; this.port.postMessage({ stopped: true }) } }
  process(inputs) {
    if (this.active && inputs[0]?.[0]) {
      const frame = inputs[0][0].slice()
      this.port.postMessage({ frame }, [frame.buffer])
    }
    return true
  }
}
registerProcessor('mailuo-speech-capture', SpeechCapture)
