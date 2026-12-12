// Speech recognisers for voice following. Each takes audio from the recording's
// own microphone track (via AudioTap) or, where the browser allows it alongside
// recording, its own recogniser. Anything that goes wrong is reported through
// onFail so the app can switch to set-speed scrolling; recording never stops.
import { isIOS } from './store.js';

const VOSK_SCRIPT = new URL('../vendor/vosk.js', import.meta.url).href;
const VOSK_MODEL_EN = new URL('../models/vosk-model-small-en-us-0.15.tar.gz', import.meta.url).href;

let voskModelPromise = null;
let voskFail = null; // failure handler of the engine that's running now

function loadScript(src) {
  return new Promise((resolve, reject) => {
    if (window.Vosk) return resolve();
    const s = document.createElement('script');
    s.src = src; s.async = true;
    s.onload = () => resolve();
    s.onerror = () => reject(new Error('Could not load the speech engine'));
    document.head.append(s);
  });
}

async function modelStoredBefore() {
  return localStorage.getItem('prompter.v1.voskStored') === VOSK_MODEL_EN;
}

/** What voice following can use for a language here, or a reason it can't. */
export function voiceSupport(lang) {
  if (lang === 'en') {
    const ok = typeof WebAssembly === 'object' && typeof Worker === 'function' && 'AudioWorkletNode' in window;
    return ok ? { engine: 'vosk' } : { engine: null, reason: "This browser can't run the speech model." };
  }
  const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
  if (isIOS) return { engine: null, reason: "Lithuanian voice following isn't available on iPhone." };
  if (SR) return { engine: 'webspeech' };
  return { engine: null, reason: "This browser can't recognise Lithuanian." };
}

/** Downloads (first time only, then it's stored on the phone) and loads the English model. */
export function preloadVosk() {
  if (!voskModelPromise) {
    voskModelPromise = (async () => {
      // fail fast when the model can't be reached (offline before the first download)
      const head = await fetch(VOSK_MODEL_EN, { method: 'HEAD' }).catch(() => null);
      if (!head || !head.ok) {
        // the engine keeps a copy after the first download, so offline can still work
        if (!(await modelStoredBefore())) throw new Error('Speech model not available');
      }
      await loadScript(VOSK_SCRIPT);
      const model = await new Promise((resolve, reject) => {
        const m = new window.Vosk.Model(VOSK_MODEL_EN, -1);
        const timer = setTimeout(() => reject(new Error('Speech model took too long to load')), 180_000);
        m.on('load', (msg) => { clearTimeout(timer); msg.result ? resolve(m) : reject(new Error('Speech model failed to load')); });
        m.on('error', (msg) => { clearTimeout(timer); reject(new Error(msg.error || 'Speech model failed to load')); });
      });
      model.on('error', (m) => voskFail?.(m.error || 'speech engine error'));
      localStorage.setItem('prompter.v1.voskStored', VOSK_MODEL_EN);
      return model;
    })();
    voskModelPromise.catch(() => { voskModelPromise = null; });
  }
  return voskModelPromise;
}

class VoskEngine {
  constructor(tap, { onText, onFail }) {
    this.tap = tap; this.onText = onText; this.onFail = onFail; this.rec = null; this.heardAny = false;
  }
  async start() {
    const model = await preloadVosk();
    const rec = new model.KaldiRecognizer(this.tap.sampleRate);
    rec.on('partialresult', (m) => { const t = m.result?.partial; if (t) { this.heardAny = true; this.onText(t); } });
    rec.on('result', (m) => { const t = m.result?.text; if (t) { this.heardAny = true; this.onText(t); } });
    rec.on('error', (m) => this.onFail(m.error || 'speech engine error'));
    voskFail = this.onFail;
    this.rec = rec;
    this.tap.onPcm = (pcm) => {
      try { rec.acceptWaveformFloat(pcm, this.tap.sampleRate); } catch (e) { this.onFail(String(e)); }
    };
    this.tap.listen(true);
  }
  stop() {
    this.tap.listen(false);
    this.tap.onPcm = null;
    voskFail = null;
    try { this.rec?.remove(); } catch { /* worker gone */ }
    this.rec = null;
  }
}

class WebSpeechEngine {
  constructor(lang, { onText, onFail }) {
    this.lang = lang === 'lt' ? 'lt-LT' : 'en-US'; this.onText = onText; this.onFail = onFail;
    this.want = false; this.rec = null; this.heardAny = false;
  }
  async start() {
    const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
    const rec = new SR();
    rec.continuous = true; rec.interimResults = true; rec.lang = this.lang;
    rec.onresult = (e) => {
      let t = '';
      for (let i = e.resultIndex; i < e.results.length; i++) t += e.results[i][0].transcript + ' ';
      if (t.trim()) { this.heardAny = true; this.onText(t.trim()); }
    };
    rec.onerror = (e) => {
      if (['not-allowed', 'audio-capture', 'service-not-allowed', 'language-not-supported', 'network'].includes(e.error)) {
        this.want = false; this.onFail(e.error);
      }
    };
    rec.onend = () => { if (this.want) setTimeout(() => { try { rec.start(); } catch { /* already started */ } }, 120); };
    this.rec = rec; this.want = true;
    rec.start();
  }
  stop() { this.want = false; try { this.rec?.stop(); } catch { /* not running */ } this.rec = null; }
}

export function createEngine(lang, tap, handlers) {
  const s = voiceSupport(lang);
  if (s.engine === 'vosk') return new VoskEngine(tap, handlers);
  if (s.engine === 'webspeech') return new WebSpeechEngine(lang, handlers);
  return null;
}
