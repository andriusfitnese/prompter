// The prompt overlay: three lines at the top of the screen, right under the lens.
// Previous line faded, current word highlighted, next line readable.
import { splitWords } from './core/text.js';

export class PromptView {
  constructor(band, win, txt) {
    this.band = band; this.win = win; this.txt = txt;
    this.words = []; this.spans = []; this.lineStarts = [0]; this.lineOf = [];
    this.pos = 0; this.lh = 40; this.size = 34; this.widthPct = 86;
  }

  setTake(text) {
    this.words = splitWords(text);
    this.txt.textContent = '';
    const frag = document.createDocumentFragment();
    this.spans = this.words.map((w, i) => {
      const s = document.createElement('span');
      s.textContent = w;
      frag.append(s);
      if (i < this.words.length - 1) frag.append(' ');
      return s;
    });
    this.txt.append(frag);
    this.pos = 0;
    this.layout();
  }

  setStyle(size, widthPct) { this.size = size; this.widthPct = widthPct; this.layout(); }

  layout() {
    this.lh = Math.round(this.size * 1.25);
    this.txt.style.fontSize = this.size + 'px';
    this.txt.style.lineHeight = this.lh + 'px';
    this.win.style.width = this.widthPct + '%';
    this.win.style.height = this.lh * 3 + 'px';
    this.band.style.paddingBottom = Math.round(this.lh * 0.7) + 'px';
    // group words into visual lines
    this.lineStarts = [];
    this.lineOf = [];
    let lastTop = -1;
    this.spans.forEach((s, i) => {
      const top = s.offsetTop;
      if (Math.abs(top - lastTop) > 2) { this.lineStarts.push(i); lastTop = top; }
      this.lineOf.push(this.lineStarts.length - 1);
    });
    if (this.lineStarts.length === 0) this.lineStarts = [0];
    this.paint();
  }

  get wordCount() { return this.words.length; }
  get currentLine() { return this.lineOf[Math.min(Math.floor(this.pos), this.words.length - 1)] ?? 0; }

  setPos(p) {
    const np = Math.max(0, Math.min(this.words.length, p));
    const changed = Math.floor(np) !== Math.floor(this.pos);
    this.pos = np;
    if (changed) this.paint();
  }

  paint() {
    const p = Math.floor(this.pos);
    const line = this.currentLine;
    this.spans.forEach((s, i) => {
      s.className = i < p ? 'done' : i === p ? 'cur' : this.lineOf[i] <= line + 2 ? 'next' : '';
    });
    // current line in the middle row; at the very start it sits on the top row
    const y = Math.max(0, (line - 1) * this.lh);
    this.txt.style.transform = `translateY(${-y}px)`;
  }

  /** Which visible row (0 top, 1 middle, 2 bottom) and line a tap at clientY hit. */
  hit(clientY) {
    const r = this.win.getBoundingClientRect();
    const firstVisible = Math.max(0, this.currentLine - 1);
    const row = Math.max(0, Math.min(2, Math.floor((clientY - r.top) / this.lh)));
    return { line: firstVisible + row, upperHalf: clientY < r.top + r.height / 2 };
  }

  /** Moves to the start of the line `delta` lines from the current one. Returns the new position. */
  stepLine(delta) {
    const target = Math.max(0, Math.min(this.lineStarts.length - 1, this.currentLine + delta));
    if (delta > 0 && target === this.currentLine) { this.setPos(this.words.length); return this.pos; }
    this.setPos(this.lineStarts[target]);
    this.paint();
    return this.pos;
  }
}
