// Prompter web app: screens and the recording flow.
import { splitTakes, scriptTitle, splitWords } from './core/text.js';
import { Follower } from './core/follower.js';
import { advance, SPEED } from './core/scroll.js';
import { settings, scripts, pending, isIOS } from './store.js';
import { PromptView } from './prompt.js';
import { AudioTap } from './audio.js';
import { createEngine, voiceSupport, preloadVosk } from './speech.js';
import { Review } from './review.js';
import { trimVideo } from './trim.js';

const $ = (id) => document.getElementById(id);
const BUILD = '__BUILD__';

// ---------- small helpers ----------
let toastTimer = 0;
function toast(text, ms = 3200) {
  const t = $('toast');
  t.textContent = text;
  t.classList.toggle('low', current === 'stage');
  t.classList.add('on');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => t.classList.remove('on'), ms);
}
let current = 'home';
function show(id) {
  current = id;
  document.querySelectorAll('.screen').forEach((s) => s.classList.toggle('on', s.id === id));
}
const slug = (s) => s.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '').slice(0, 24) || 'script';
const stamp = () => { const d = new Date(); const p = (n) => String(n).padStart(2, '0'); return `${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}-${p(d.getHours())}${p(d.getMinutes())}${p(d.getSeconds())}`; };

// ---------- home ----------
let scriptId = null;
function renderHome() {
  const list = $('script-list');
  list.textContent = '';
  const all = scripts.all();
  $('empty-hint').hidden = all.length > 0;
  for (const s of all) {
    const li = document.createElement('li');
    const b = document.createElement('button');
    const title = document.createElement('span');
    title.className = 'title';
    title.textContent = scriptTitle(s.text);
    const meta = document.createElement('span');
    meta.className = 'meta';
    const n = splitTakes(s.text).length;
    meta.textContent = `${n} take${n === 1 ? '' : 's'} · ${new Date(s.updated).toLocaleDateString()}`;
    b.append(title, meta);
    b.addEventListener('click', () => openEditor(s.id));
    li.append(b);
    list.append(li);
  }
  pending.get().then((p) => { $('recover').hidden = !p; });
}
$('new-script').addEventListener('click', () => openEditor(scripts.create('').id));
$('home-settings').addEventListener('click', openSettings);

// ---------- editor ----------
function openEditor(id) {
  scriptId = id;
  const s = scripts.get(id);
  $('script').value = s ? s.text : '';
  updateCount();
  show('editor');
  if (!s || !s.text) setTimeout(() => $('script').focus(), 50);
}
function updateCount() {
  const takes = splitTakes($('script').value);
  const words = takes.reduce((n, t) => n + splitWords(t).length, 0);
  $('editor-count').textContent = takes.length ? `${takes.length} take${takes.length === 1 ? '' : 's'} · ${words} words` : '';
  $('open-camera').disabled = takes.length === 0;
}
let saveTimer = 0;
$('script').addEventListener('input', () => {
  updateCount();
  clearTimeout(saveTimer);
  saveTimer = setTimeout(() => scripts.update(scriptId, $('script').value), 300);
});
$('editor-back').addEventListener('click', () => {
  clearTimeout(saveTimer);
  const text = $('script').value;
  if (!text.trim()) scripts.remove(scriptId); else scripts.update(scriptId, text);
  renderHome(); show('home');
});
$('editor-delete').addEventListener('click', () => {
  if (!confirm('Delete this script? This can’t be undone.')) return;
  scripts.remove(scriptId);
  renderHome(); show('home');
});
$('open-camera').addEventListener('click', () => {
  scripts.update(scriptId, $('script').value);
  openStage();
});

// ---------- settings ----------
function segment(id, key, onChange) {
  const box = $(id);
  const paint = () => box.querySelectorAll('button').forEach((b) => b.classList.toggle('on', b.dataset.v === settings.get(key)));
  box.querySelectorAll('button').forEach((b) => b.addEventListener('click', () => { settings.set(key, b.dataset.v); paint(); onChange?.(); }));
  paint();
}
function range(id, out, key, fmt = (v) => v) {
  const el = $(id);
  el.value = settings.get(key);
  $(out).textContent = fmt(el.value);
  el.addEventListener('input', () => {
    settings.set(key, +el.value);
    $(out).textContent = fmt(el.value);
    prompt.setStyle(settings.get('size'), settings.get('width'));
  });
}
function modeNote() {
  const s = voiceSupport(settings.get('lang'));
  let note = '';
  if (settings.get('mode') === 'voice') {
    if (!s.engine) note = s.reason + ' Set speed is used instead.';
    else if (s.engine === 'vosk') note = isIOS
      ? 'Beta on iPhone. Downloads a 40 MB speech model once, then works offline. If it stops, the prompt switches to set speed.'
      : 'Downloads a 40 MB speech model once, then works offline.';
    else note = 'Uses the browser’s speech recognition, which needs a connection.';
  }
  $('mode-note').textContent = note;
}
function openSettings() { modeNote(); $('settings').showModal(); }
segment('set-mode', 'mode', () => { modeNote(); paintModeChip(); });
segment('set-lang', 'lang', modeNote);
range('set-wpm', 'out-wpm', 'wpm');
range('set-size', 'out-size', 'size', (v) => v + ' px');
range('set-width', 'out-width', 'width', (v) => v + '%');
$('set-mirror').checked = settings.get('mirror');
$('set-mirror').addEventListener('change', () => { settings.set('mirror', $('set-mirror').checked); $('cam').classList.toggle('mirror', $('set-mirror').checked); });
$('settings').addEventListener('click', (e) => { if (e.target === $('settings')) $('settings').close(); });
$('build-info').textContent = `Version ${BUILD === '__BUILD__' ? 'dev' : BUILD.slice(0, 7)}`;

// ---------- stage ----------
const prompt = new PromptView($('band'), $('win'), $('txt'));
const tap = new AudioTap();
let stream = null, wake = null;
let takes = [], ti = 0;
let mode = 'speed';           // what this take is using right now
let state = 'idle';           // idle | countdown | recording
let engine = null, follower = null;
let autoRaf = 0, autoLast = 0, paused = false;
let recorder = null, chunks = [], recStart = 0, elapsedTimer = 0, watchdog = 0;
let thumbs = [], thumbTimer = 0;

// Small frames of the live preview for the review filmstrip (no seeking needed later).
function grabThumb() {
  const v = $('cam');
  if (!v.videoWidth) return;
  const c = document.createElement('canvas');
  c.width = 54; c.height = 96;
  const sc = Math.max(c.width / v.videoWidth, c.height / v.videoHeight);
  c.getContext('2d').drawImage(v, (c.width - v.videoWidth * sc) / 2, (c.height - v.videoHeight * sc) / 2, v.videoWidth * sc, v.videoHeight * sc);
  thumbs.push({ t: (performance.now() - recStart) / 1000, canvas: c });
}

function wantedMode() {
  if (settings.get('mode') !== 'voice') return 'speed';
  return voiceSupport(settings.get('lang')).engine ? 'voice' : 'speed';
}
function paintModeChip() { $('stage-mode').textContent = settings.get('mode') === 'voice' ? 'Voice' : `${settings.get('wpm')} wpm`; }
function setStatus(text, cls = '') { const s = $('status'); s.textContent = text; s.className = 'pill ' + cls; }

async function openStage() {
  const s = scripts.get(scriptId);
  takes = splitTakes(s ? s.text : '');
  if (!takes.length) { toast('Write a script first'); return; }
  try {
    if (new URLSearchParams(location.search).has('demo')) {
      stream = (await import('./demo-stream.js')).demoStream();
    } else {
      stream = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: 'user', width: { ideal: 1920 }, height: { ideal: 1080 }, frameRate: { ideal: 30 } },
        audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: false, channelCount: { ideal: 1 } },
      });
    }
  } catch (e) {
    toast(location.protocol !== 'https:' && location.hostname !== 'localhost'
      ? 'The camera needs the https link.'
      : "Couldn't open the camera. Allow camera and microphone for this site in Settings.", 5000);
    return;
  }
  $('cam').srcObject = stream;
  $('cam').classList.toggle('mirror', settings.get('mirror'));
  show('stage');
  ti = Math.min(ti, takes.length - 1);
  loadTake();
  paintModeChip();
  keepAwake();
  if (settings.get('mode') === 'voice') {
    const sup = voiceSupport(settings.get('lang'));
    if (!sup.engine) { toast(sup.reason + ' Scrolling at your set speed instead.', 4500); }
    else if (sup.engine === 'vosk') {
      setStatus('Loading voice model…');
      preloadVosk().then(() => { if (state === 'idle') setStatus('Voice ready', 'live'); })
        .catch(() => { if (state === 'idle') setStatus('Voice model unavailable · set speed', 'warn'); });
    }
  }
  if (!$('status').textContent) idleStatus();
}

function idleStatus() {
  setStatus(wantedMode() === 'voice' ? 'Follows your voice' : `${settings.get('wpm')} wpm · tap your line to pause`);
}

function loadTake() {
  prompt.setStyle(settings.get('size'), settings.get('width'));
  prompt.setTake(takes[ti]);
  $('take-label').textContent = `${ti + 1}/${takes.length}`;
  $('take-prev').disabled = ti === 0;
  $('take-next').disabled = ti >= takes.length - 1;
}

async function keepAwake() {
  try { wake = await navigator.wakeLock?.request('screen'); } catch { /* not allowed now; retried on visibility */ }
}
document.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'visible' && stream && current !== 'home') keepAwake();
});

function closeStage() {
  if (state !== 'idle') stopRecording(true);
  stopFollowing();
  stream?.getTracks().forEach((t) => t.stop());
  stream = null;
  tap.close();
  try { wake?.release(); } catch { /* already released */ }
  wake = null;
  renderHome(); show('home');
}

$('stage-close').addEventListener('click', closeStage);
$('take-prev').addEventListener('click', () => { if (state === 'idle' && ti > 0) { ti--; loadTake(); } });
$('take-next').addEventListener('click', () => { if (state === 'idle' && ti < takes.length - 1) { ti++; loadTake(); } });
$('stage-mode').addEventListener('click', () => {
  if (state !== 'idle') return;
  settings.set('mode', settings.get('mode') === 'voice' ? 'speed' : 'voice');
  paintModeChip(); idleStatus();
  if (settings.get('mode') === 'voice') {
    const sup = voiceSupport(settings.get('lang'));
    if (!sup.engine) toast(sup.reason);
    else if (sup.engine === 'vosk') preloadVosk().catch(() => {});
  }
});

// Tapping the prompt: the line above goes back a line, the line below goes forward.
// In set-speed mode, tapping the line you're reading pauses or resumes.
$('band').addEventListener('click', (e) => {
  if (!prompt.wordCount) return;
  const hit = prompt.hit(e.clientY);
  if (mode === 'speed' && state === 'recording' && hit.line === prompt.currentLine) {
    paused = !paused;
    setStatus(paused ? 'Paused · tap your line to resume' : `${settings.get('wpm')} wpm`, paused ? 'warn' : '');
    return;
  }
  const delta = mode === 'speed' && state === 'recording'
    ? (hit.line < prompt.currentLine ? -1 : 1)
    : (hit.upperHalf ? -1 : 1);
  const p = prompt.stepLine(delta);
  follower?.setPosition(p);
});

// ---------- following ----------
function startSpeed() {
  mode = 'speed'; paused = false;
  setStatus(`${settings.get('wpm')} wpm · tap your line to pause`);
  autoLast = performance.now();
  cancelAnimationFrame(autoRaf);
  const step = (t) => {
    const dt = (t - autoLast) / 1000; autoLast = t;
    if (!paused) prompt.setPos(advance(prompt.pos, dt, settings.get('wpm'), prompt.wordCount));
    autoRaf = requestAnimationFrame(step);
  };
  autoRaf = requestAnimationFrame(step);
}

function fallBackToSpeed(why) {
  if (mode !== 'voice') return;
  console.warn('voice following stopped:', why);
  try { engine?.stop(); } catch { /* already stopped */ }
  engine = null;
  clearInterval(watchdog);
  startSpeed();
  setStatus(`Voice off · ${settings.get('wpm')} wpm`, 'warn');
  toast(`Voice following stopped, so it's scrolling at ${settings.get('wpm')} wpm. Recording continues.`, 4500);
}

async function startVoice() {
  mode = 'voice';
  follower = new Follower(prompt.words);
  engine = createEngine(settings.get('lang'), tap, {
    onText: (text) => { if (mode === 'voice') prompt.setPos(follower.hear(text)); },
    onFail: (why) => fallBackToSpeed(why),
  });
  if (!engine) { fallBackToSpeed('no engine'); return; }
  setStatus('Listening', 'live');
  try {
    if (engine.constructor.name === 'VoskEngine' || voiceSupport(settings.get('lang')).engine === 'vosk') {
      // don't wait on a download in the middle of a take
      const ready = await Promise.race([preloadVosk().then(() => true), new Promise((r) => setTimeout(() => r(false), 300))]);
      if (!ready) { fallBackToSpeed('model still loading'); return; }
    }
    await engine.start();
  } catch (e) { fallBackToSpeed(e); return; }
  // If there's clearly speech but no words come back for 8 seconds, give up on voice.
  let loudSeconds = 0;
  clearInterval(watchdog);
  watchdog = setInterval(() => {
    if (mode !== 'voice' || !engine) { clearInterval(watchdog); return; }
    const recent = tap.levels.slice(-50);
    if (recent.length && Math.max(...recent) > -38) loudSeconds++;
    if (!engine.heardAny && loudSeconds >= 8) fallBackToSpeed('no words recognised');
  }, 1000);
}

function stopFollowing() {
  cancelAnimationFrame(autoRaf);
  clearInterval(watchdog);
  try { engine?.stop(); } catch { /* already stopped */ }
  engine = null;
}

// ---------- recording ----------
function pickType() {
  const types = ['video/mp4;codecs=avc1.640028,mp4a.40.2', 'video/mp4;codecs=avc1,mp4a', 'video/mp4', 'video/webm;codecs=vp9,opus', 'video/webm;codecs=vp8,opus', 'video/webm'];
  return types.find((t) => window.MediaRecorder && MediaRecorder.isTypeSupported(t)) || '';
}

async function countdown() {
  const c = $('countdown');
  for (const n of [3, 2, 1]) {
    if (state !== 'countdown') break;
    c.textContent = n;
    await new Promise((r) => setTimeout(r, 1000));
  }
  c.textContent = '';
}

$('recbtn').addEventListener('click', async () => {
  if (state === 'recording') { stopRecording(); return; }
  if (state === 'countdown') { state = 'idle'; $('countdown').textContent = ''; $('recbtn').classList.remove('on'); idleStatus(); return; }
  if (!window.MediaRecorder) { toast("This browser can't record video."); return; }
  state = 'countdown';
  $('recbtn').classList.add('on');
  $('recbtn').setAttribute('aria-label', 'Stop recording');
  // must happen inside the tap: iOS only starts audio processing on a user gesture
  try { await tap.attach(stream); } catch (e) { console.warn('audio tap unavailable', e); }
  prompt.setPos(0);
  await countdown();
  if (state !== 'countdown') return;
  startRecording();
});

function startRecording() {
  const type = pickType();
  chunks = [];
  try {
    recorder = new MediaRecorder(stream, { ...(type ? { mimeType: type } : {}), videoBitsPerSecond: 12_000_000, audioBitsPerSecond: 192_000 });
  } catch {
    recorder = new MediaRecorder(stream);
  }
  recorder.ondataavailable = (e) => { if (e.data && e.data.size) chunks.push(e.data); };
  recorder.onstop = onRecorded;
  recorder.onerror = (e) => toast('Recording error: ' + (e.error?.message || 'unknown'), 5000);
  recorder.start();
  state = 'recording';
  $('stage').classList.add('recording');
  recStart = performance.now();
  if (tap.ready) tap.startLevels();
  thumbs = []; grabThumb();
  thumbTimer = setInterval(grabThumb, 500);
  $('elapsed').hidden = false;
  elapsedTimer = setInterval(() => {
    const s = Math.floor((performance.now() - recStart) / 1000);
    $('elapsed').textContent = `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
  }, 250);
  if (wantedMode() === 'voice' && tap.ready) startVoice(); else startSpeed();
}

let levels = [];
function stopRecording(discard = false) {
  state = 'idle';
  $('stage').classList.remove('recording');
  $('recbtn').classList.remove('on');
  $('recbtn').setAttribute('aria-label', 'Start recording');
  clearInterval(elapsedTimer);
  clearInterval(thumbTimer);
  $('elapsed').hidden = true;
  $('elapsed').textContent = '0:00';
  stopFollowing();
  levels = tap.ready ? tap.stopLevels() : [];
  if (discard && recorder) recorder.onstop = null;
  try { if (recorder && recorder.state !== 'inactive') recorder.stop(); } catch { /* already stopped */ }
  idleStatus();
}

const review = new Review();
let take = null; // { blob, levels, hop, scriptId, index, title }

async function onRecorded() {
  const blob = new Blob(chunks, { type: recorder.mimeType || 'video/mp4' });
  chunks = [];
  if (!blob.size) { toast('The recording came out empty. Try again.'); return; }
  const s = scripts.get(scriptId);
  take = { blob, levels, hop: tap.hopSec, scriptId, index: ti, title: scriptTitle(s?.text || ''), created: Date.now() };
  pending.put(take); // kept until it's saved
  show('review');
  await review.open(blob, levels, tap.hopSec, thumbs);
}

// ---------- review and saving ----------
$('redo').addEventListener('click', async () => {
  review.close();
  await pending.clear();
  take = null;
  if (stream) { show('stage'); prompt.setPos(0); } else { renderHome(); show('home'); }
});

let saveFile = null;
$('save').addEventListener('click', async () => {
  if (!take) return;
  review.stopPreview();
  const sheet = $('saving');
  sheet.hidden = false;
  $('share-btn').hidden = true; $('saving-cancel').hidden = true;
  $('saving-text').textContent = 'Trimming…';
  $('saving-progress').hidden = false; $('saving-progress').value = 0;
  const { start, end } = review.trimmed;
  const full = start <= 0.001 && end >= review.duration - 0.001;
  let out = take.blob, note = '';
  if (!full) {
    try {
      const t0 = performance.now();
      const r = await trimVideo(take.blob, start, end, (p) => { $('saving-progress').value = p; });
      out = r.blob; note = r.note;
      console.info(`trim: ${r.method} in ${Math.round(performance.now() - t0)} ms`);
    } catch (e) {
      console.error('trim failed', e);
      out = take.blob;
      note = "Couldn't trim this take, so the full recording is saved.";
    }
  }
  const ext = out.type.includes('webm') ? 'webm' : 'mp4';
  const name = `prompter_${slug(take.title)}_take${String(take.index + 1).padStart(2, '0')}_${stamp()}.${ext}`;
  saveFile = new File([out], name, { type: out.type || 'video/mp4' });
  $('saving-progress').hidden = true;
  const canShare = navigator.canShare && navigator.canShare({ files: [saveFile] });
  $('saving-text').textContent = (note ? note + ' ' : '') + (canShare
    ? (isIOS ? 'Ready. In the share sheet, tap “Save Video”.' : 'Ready. Choose where to save it.')
    : 'Ready to download.');
  $('share-btn').textContent = canShare ? (isIOS ? 'Save to Photos' : 'Save video') : 'Download';
  $('share-btn').hidden = false; $('saving-cancel').hidden = false;
});

$('saving-cancel').addEventListener('click', () => { $('saving').hidden = true; saveFile = null; });

$('share-btn').addEventListener('click', async () => {
  if (!saveFile) return;
  try {
    if (navigator.canShare && navigator.canShare({ files: [saveFile] })) {
      await navigator.share({ files: [saveFile] });
    } else {
      const a = document.createElement('a');
      a.href = URL.createObjectURL(saveFile); a.download = saveFile.name;
      document.body.append(a); a.click(); a.remove();
      setTimeout(() => URL.revokeObjectURL(a.href), 10_000);
    }
  } catch (e) {
    if (e.name === 'AbortError') return; // share sheet closed: stay here, nothing lost
    toast("Couldn't save: " + e.message, 5000);
    return;
  }
  await pending.clear();
  $('saving').hidden = true;
  review.close();
  const saved = take.index + 1;
  take = null; saveFile = null;
  if (stream) {
    if (ti < takes.length - 1) { ti++; loadTake(); toast(`Take ${saved} saved. Take ${ti + 1} is ready.`); }
    else { loadTake(); toast(`Take ${saved} saved. That was the last take.`); }
    show('stage');
  } else { renderHome(); show('home'); toast(`Take ${saved} saved.`); }
});

// recover a take that was recorded but never saved
$('recover-open').addEventListener('click', async () => {
  const p = await pending.get();
  if (!p) { $('recover').hidden = true; return; }
  take = p;
  scriptId = p.scriptId;
  show('review');
  await review.open(p.blob, p.levels, p.hop);
});

// ---------- shared text (Android Chrome share target) ----------
const params = new URLSearchParams(location.search);
const shared = [params.get('title'), params.get('text'), params.get('url')].filter(Boolean).join('\n');
if (shared.trim()) {
  history.replaceState(null, '', location.pathname + (params.has('demo') ? '?demo' : ''));
  openEditor(scripts.create(shared.trim()).id);
} else {
  renderHome();
}
window.addEventListener('resize', () => prompt.layout());
window.addEventListener('orientationchange', () => setTimeout(() => prompt.layout(), 300));

// ---------- offline and updates ----------
if ('serviceWorker' in navigator && location.protocol === 'https:') {
  navigator.serviceWorker.register('sw.js').catch((e) => console.warn('service worker', e));
  let reloading = false;
  navigator.serviceWorker.addEventListener('controllerchange', () => {
    // a new version took over: reload when it can't interrupt anything
    if (reloading) return;
    if (current === 'home') { reloading = true; location.reload(); }
    else toast('An update is ready. It applies next time you open the app.');
  });
}
