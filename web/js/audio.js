// Taps the recording's own microphone track with Web Audio. This is a second
// reader of the same track, not a second microphone capture, so the recording
// keeps full-quality audio and iOS never has to share the mic.
export class AudioTap {
  constructor() {
    this.ctx = null; this.node = null; this.source = null;
    this.levels = []; this.onPcm = null; this.ready = false;
  }

  get hopSec() { return 0.02; }
  get sampleRate() { return this.ctx ? this.ctx.sampleRate : 48000; }

  /** Call from a tap handler: iOS only lets an AudioContext start on a user gesture. */
  async attach(stream) {
    if (!window.AudioContext && !window.webkitAudioContext) throw new Error('No Web Audio');
    if (!this.ctx) {
      const AC = window.AudioContext || window.webkitAudioContext;
      this.ctx = new AC();
    }
    if (this.ctx.state !== 'running') await this.ctx.resume();
    if (!this.node) {
      if (!this.ctx.audioWorklet) throw new Error('No AudioWorklet');
      await this.ctx.audioWorklet.addModule(new URL('./audio-worklet.js', import.meta.url));
      this.node = new AudioWorkletNode(this.ctx, 'prompter-tap', { numberOfInputs: 1, numberOfOutputs: 1, outputChannelCount: [1] });
      this.node.port.onmessage = (e) => {
        if (e.data.levels) this.levels.push(...e.data.levels);
        if (e.data.pcm && this.onPcm) this.onPcm(e.data.pcm);
      };
      const mute = this.ctx.createGain();
      mute.gain.value = 0;
      this.node.connect(mute).connect(this.ctx.destination);
    }
    if (this.source) this.source.disconnect();
    this.source = this.ctx.createMediaStreamSource(new MediaStream(stream.getAudioTracks()));
    this.source.connect(this.node);
    this.ready = true;
  }

  startLevels() { this.levels = []; this.node?.port.postMessage({ levels: true }); }
  stopLevels() { this.node?.port.postMessage({ levels: false }); return this.levels.slice(); }
  listen(on) { this.node?.port.postMessage({ listen: on }); }

  async close() {
    try { this.source?.disconnect(); } catch { /* already gone */ }
    this.source = null;
    this.ready = false;
  }
}
