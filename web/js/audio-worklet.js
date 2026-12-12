// Runs on the audio thread. Reads the camera stream's microphone track (the same
// one MediaRecorder records; nothing here touches the recording) and posts:
//  - audio levels in dBFS every 20 ms, used to pre-place the trim handles
//  - raw audio blocks for the speech recogniser, while listening is on
class TapProcessor extends AudioWorkletProcessor {
  constructor() {
    super();
    this.hop = Math.round(sampleRate * 0.02);
    this.sum = 0; this.count = 0;
    this.levels = false; this.pendingLevels = [];
    this.listen = false; this.block = new Float32Array(4096); this.fill = 0;
    this.port.onmessage = (e) => {
      const m = e.data || {};
      if ('levels' in m) { this.levels = m.levels; this.sum = 0; this.count = 0; this.pendingLevels = []; }
      if ('listen' in m) { this.listen = m.listen; this.fill = 0; }
    };
  }
  process(inputs) {
    const ch = inputs[0] && inputs[0][0];
    if (!ch) return true;
    if (this.levels) {
      for (let i = 0; i < ch.length; i++) {
        const v = ch[i];
        this.sum += v * v;
        if (++this.count >= this.hop) {
          const rms = Math.sqrt(this.sum / this.count);
          this.pendingLevels.push(20 * Math.log10(rms + 1e-9));
          this.sum = 0; this.count = 0;
        }
      }
      if (this.pendingLevels.length >= 10) { this.port.postMessage({ levels: this.pendingLevels }); this.pendingLevels = []; }
    }
    if (this.listen) {
      let i = 0;
      while (i < ch.length) {
        const n = Math.min(ch.length - i, this.block.length - this.fill);
        this.block.set(ch.subarray(i, i + n), this.fill);
        this.fill += n; i += n;
        if (this.fill === this.block.length) {
          this.port.postMessage({ pcm: this.block }, [this.block.buffer]);
          this.block = new Float32Array(4096); this.fill = 0;
        }
      }
    }
    return true;
  }
}
registerProcessor('prompter-tap', TapProcessor);
