// Review screen: watch the take, drag the trim handles over a filmstrip and
// waveform, nudge each handle a frame at a time and preview the trimmed clip.
import { planTrim, nudge, clampHandles, snapNearest, formatSeconds, TRIM } from './core/trim.js';

const $ = (id) => document.getElementById(id);

export class Review {
  constructor() {
    this.video = $('play');
    this.timeline = $('timeline');
    this.start = 0; this.end = 0; this.duration = 0;
    this.url = null; this.levels = []; this.hop = 0.02;
    this.previewing = false; this.raf = 0;
    this.bindHandles();
    document.querySelectorAll('.nudge button').forEach((b) => {
      b.addEventListener('click', () => this.nudgeHandle(b.dataset.h, +b.dataset.f));
    });
    $('play-toggle').addEventListener('click', () => (this.previewing ? this.stopPreview() : this.preview()));
    this.video.addEventListener('click', () => (this.previewing ? this.stopPreview() : this.preview()));
    window.addEventListener('resize', () => { if (this.duration) { this.drawWave(); this.place(); } });
  }

  /** Shows a recorded take. Resolves once the handles are placed. */
  async open(blob, levels, hop, thumbs = null) {
    this.close();
    this.levels = levels || []; this.hop = hop || 0.02;
    this.url = URL.createObjectURL(blob);
    this.video.src = this.url;
    this.video.muted = false;
    await new Promise((resolve) => {
      if (this.video.readyState >= 1) return resolve();
      this.video.addEventListener('loadedmetadata', resolve, { once: true });
      this.video.addEventListener('error', resolve, { once: true });
    });
    this.duration = await this.realDuration();
    const plan = planTrim(this.levels, this.hop, this.duration);
    this.start = plan.start; this.end = plan.end;
    this.drawWave();
    this.place();
    this.seek(this.start);
    if (thumbs && thumbs.length) this.stripFromThumbs(thumbs);
    else this.filmstrip(blob).catch(() => { /* the waveform alone is still useful */ });
  }

  close() {
    this.stopPreview();
    if (this.url) URL.revokeObjectURL(this.url);
    this.url = null;
    this.video.removeAttribute('src');
    this.video.load();
    $('strip').textContent = '';
  }

  // MediaRecorder files can report Infinity until the end has been seen.
  async realDuration() {
    const v = this.video;
    if (Number.isFinite(v.duration) && v.duration > 0) return v.duration;
    return new Promise((resolve) => {
      const done = () => { v.removeEventListener('durationchange', check); v.currentTime = 0; resolve(Number.isFinite(v.duration) ? v.duration : this.levels.length * this.hop); };
      const check = () => { if (Number.isFinite(v.duration)) done(); };
      v.addEventListener('durationchange', check);
      v.currentTime = 1e7;
      setTimeout(done, 1500);
    });
  }

  get trimmed() { return { start: this.start, end: this.end }; }

  xOf(t) { return (t / this.duration) * this.timeline.clientWidth; }
  tOf(x) { return Math.max(0, Math.min(this.duration, (x / this.timeline.clientWidth) * this.duration)); }

  place() {
    const w = this.timeline.clientWidth;
    const xs = this.xOf(this.start), xe = this.xOf(this.end);
    $('h-start').style.left = xs + 'px';
    $('h-end').style.left = xe + 'px';
    $('shade-l').style.width = xs + 'px';
    $('shade-r').style.width = Math.max(0, w - xe) + 'px';
    $('t-start').textContent = formatSeconds(this.start);
    $('t-end').textContent = formatSeconds(this.end);
    $('t-len').textContent = formatSeconds(this.end - this.start) + ' kept';
    $('h-start').setAttribute('aria-valuetext', formatSeconds(this.start));
    $('h-end').setAttribute('aria-valuetext', formatSeconds(this.end));
  }

  seek(t) {
    try { this.video.currentTime = Math.min(Math.max(0, t), Math.max(0, this.duration - 0.001)); } catch { /* not seekable yet */ }
  }

  setHandle(which, t) {
    const snapped = snapNearest(t);
    const r = which === 'start'
      ? clampHandles(snapped, this.end, this.duration, 'start')
      : clampHandles(this.start, Math.min(this.duration, snapped), this.duration, 'end');
    this.start = r.start; this.end = r.end;
    this.place();
    this.seek(which === 'start' ? this.start : Math.max(0, this.end - 1 / TRIM.fps));
  }

  nudgeHandle(which, frames) {
    this.stopPreview();
    const t = which === 'start' ? this.start : this.end;
    this.setHandle(which, nudge(t, frames, 0, this.duration));
  }

  bindHandles() {
    for (const which of ['start', 'end']) {
      const h = $('h-' + which);
      h.addEventListener('pointerdown', (e) => {
        e.preventDefault();
        this.stopPreview();
        h.setPointerCapture(e.pointerId);
        const rect = this.timeline.getBoundingClientRect();
        const move = (ev) => this.setHandle(which, this.tOf(ev.clientX - rect.left));
        const up = () => { h.removeEventListener('pointermove', move); h.removeEventListener('pointerup', up); h.removeEventListener('pointercancel', up); };
        h.addEventListener('pointermove', move);
        h.addEventListener('pointerup', up);
        h.addEventListener('pointercancel', up);
      });
      h.addEventListener('keydown', (e) => {
        if (e.key === 'ArrowLeft') { this.nudgeHandle(which, e.shiftKey ? -10 : -1); e.preventDefault(); }
        if (e.key === 'ArrowRight') { this.nudgeHandle(which, e.shiftKey ? 10 : 1); e.preventDefault(); }
      });
    }
    // tapping the strip moves the playhead there
    this.timeline.addEventListener('pointerdown', (e) => {
      if (e.target.classList.contains('handle')) return;
      this.stopPreview();
      const rect = this.timeline.getBoundingClientRect();
      this.seek(this.tOf(e.clientX - rect.left));
    });
  }

  preview() {
    this.previewing = true;
    $('play-toggle').textContent = '❚❚ Pause';
    if (this.video.currentTime < this.start || this.video.currentTime >= this.end - 0.05) this.seek(this.start);
    this.video.play().catch(() => this.stopPreview());
    const ph = $('playhead');
    ph.style.display = 'block';
    const tick = () => {
      const t = this.video.currentTime;
      ph.style.left = this.xOf(t) + 'px';
      if (t >= this.end) { this.stopPreview(); this.seek(this.end - 1 / TRIM.fps); return; }
      if (this.previewing) this.raf = requestAnimationFrame(tick);
    };
    this.raf = requestAnimationFrame(tick);
  }

  stopPreview() {
    if (!this.previewing) return;
    this.previewing = false;
    cancelAnimationFrame(this.raf);
    this.video.pause();
    $('play-toggle').textContent = '▶︎ Play trimmed';
    $('playhead').style.display = 'none';
  }

  drawWave() {
    const c = $('wave');
    const dpr = window.devicePixelRatio || 1;
    c.width = Math.max(1, Math.round(c.clientWidth * dpr));
    c.height = Math.max(1, Math.round(c.clientHeight * dpr));
    const g = c.getContext('2d');
    g.clearRect(0, 0, c.width, c.height);
    if (!this.levels.length) return;
    const cols = Math.floor(c.width / (2 * dpr));
    g.fillStyle = 'rgba(255, 212, 0, 0.85)';
    for (let i = 0; i < cols; i++) {
      const a = Math.floor((i / cols) * this.levels.length);
      const b = Math.max(a + 1, Math.floor(((i + 1) / cols) * this.levels.length));
      let peak = -100;
      for (let k = a; k < b && k < this.levels.length; k++) peak = Math.max(peak, this.levels[k]);
      const norm = Math.max(0, Math.min(1, (peak + 60) / 55)); // -60 dB .. -5 dB
      const h = Math.max(1, norm * c.height);
      g.fillRect(i * 2 * dpr, c.height - h, dpr * 1.4, h);
    }
  }

  stripFromThumbs(thumbs) {
    const strip = $('strip');
    const count = Math.max(5, Math.min(10, Math.round(this.timeline.clientWidth / 48)));
    for (let i = 0; i < count; i++) {
      const t = ((i + 0.5) / count) * this.duration;
      let best = thumbs[0];
      for (const th of thumbs) if (Math.abs(th.t - t) < Math.abs(best.t - t)) best = th;
      const c = document.createElement('canvas');
      c.width = best.canvas.width; c.height = best.canvas.height;
      c.getContext('2d').drawImage(best.canvas, 0, 0);
      strip.append(c);
    }
  }

  // Frames along the clip, grabbed from a second hidden player (recovered takes).
  async filmstrip(blob) {
    const strip = $('strip');
    const count = Math.max(5, Math.min(10, Math.round(this.timeline.clientWidth / 48)));
    const v = document.createElement('video');
    v.muted = true; v.playsInline = true; v.preload = 'auto';
    const url = URL.createObjectURL(blob);
    v.src = url;
    try {
      await new Promise((res, rej) => { v.onloadeddata = res; v.onerror = rej; setTimeout(res, 3000); });
      const canvases = [];
      for (let i = 0; i < count; i++) {
        const cv = document.createElement('canvas');
        cv.width = 54; cv.height = 96;
        strip.append(cv);
        canvases.push(cv);
      }
      for (let i = 0; i < count; i++) {
        const t = ((i + 0.5) / count) * this.duration;
        await new Promise((res) => { v.onseeked = res; v.currentTime = t; setTimeout(res, 1200); });
        const cv = canvases[i];
        const g = cv.getContext('2d');
        const vw = v.videoWidth || 9, vh = v.videoHeight || 16;
        const scale = Math.max(cv.width / vw, cv.height / vh);
        g.drawImage(v, (cv.width - vw * scale) / 2, (cv.height - vh * scale) / 2, vw * scale, vh * scale);
      }
    } finally {
      URL.revokeObjectURL(url);
      v.removeAttribute('src'); v.load();
    }
  }
}
