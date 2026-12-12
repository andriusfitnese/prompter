// Scripts and settings live in localStorage; an unsaved take lives in IndexedDB
// so a reload (or iOS closing the app) never loses it.
import { SPEED } from './core/scroll.js';

const KEY = 'prompter.v1.';
const read = (k, d) => { try { const v = localStorage.getItem(KEY + k); return v === null ? d : JSON.parse(v); } catch { return d; } };
const write = (k, v) => { try { localStorage.setItem(KEY + k, JSON.stringify(v)); } catch { /* storage full or private mode */ } };

export const isIOS = /iPad|iPhone|iPod/.test(navigator.userAgent) ||
  (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);

const DEFAULTS = {
  // On iPhone voice following is a beta, so set speed is the default there.
  mode: isIOS ? 'speed' : 'voice',
  lang: 'en',
  wpm: SPEED.default,
  size: 34,
  width: 86,
  mirror: true,
};

export const settings = {
  get(k) { return read('set.' + k, DEFAULTS[k]); },
  set(k, v) { write('set.' + k, v); },
};

// ---- scripts ----
const newId = () => Date.now().toString(36) + Math.random().toString(36).slice(2, 7);

export const scripts = {
  all() { return read('scripts', []).sort((a, b) => b.updated - a.updated); },
  get(id) { return read('scripts', []).find((s) => s.id === id) || null; },
  create(text = '') {
    const list = read('scripts', []);
    const s = { id: newId(), text, updated: Date.now() };
    list.push(s);
    write('scripts', list);
    return s;
  },
  update(id, text) {
    const list = read('scripts', []);
    const s = list.find((x) => x.id === id);
    if (s) { s.text = text; s.updated = Date.now(); write('scripts', list); }
  },
  remove(id) { write('scripts', read('scripts', []).filter((s) => s.id !== id)); },
};

// One-time import of the prototype's single saved script.
(() => {
  try {
    const old = localStorage.getItem('pr_script');
    if (old && read('scripts', null) === null) {
      const t = JSON.parse(old);
      if (t && t.trim()) scripts.create(t);
    }
  } catch { /* nothing to import */ }
})();

// ---- pending (unsaved) take ----
function db() {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open('prompter', 1);
    req.onupgradeneeded = () => req.result.createObjectStore('pending');
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}
async function tx(mode, fn) {
  const d = await db();
  return new Promise((resolve, reject) => {
    const t = d.transaction('pending', mode);
    const r = fn(t.objectStore('pending'));
    t.oncomplete = () => { d.close(); resolve(r && r.result); };
    t.onerror = () => { d.close(); reject(t.error); };
  });
}

export const pending = {
  /** Keeps the untrimmed recording until it has been saved. */
  async put(take) { try { await tx('readwrite', (s) => s.put(take, 'take')); } catch (e) { console.warn('pending.put', e); } },
  async get() { try { return (await tx('readonly', (s) => s.get('take'))) || null; } catch { return null; } },
  async clear() { try { await tx('readwrite', (s) => s.delete('take')); } catch { /* ignore */ } },
};
