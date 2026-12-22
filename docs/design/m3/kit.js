/* Circa mockup kit. A fragment (src/<name>.html) is the content of one phone screen; build.py renders it twice
   (light, dark), so never use ids. First line of a fragment: <!-- cx: phone · title: Sleep -->  (or "cx: sheet").
   Reviewer notes: <aside class="cx-notes"><ul><li>…</li></ul></aside> anywhere in the fragment. Times are "HH:MM".

   DRAWINGS (custom elements)
   <cx-ring size="150" value="78" conf="solid" settle><span class="cx-fig"><i class="cx-c">c.</i>78</span></cx-ring>
       conf solid | fair | rough = the gap before the dot. Children are the centre content. settle = animate, replay on tap
       state="loading" | "empty" | "learning" n="4" (learning also takes value) · nodot (a past day) · icon (24 px, currentColor)
   <cx-band lo="52" hi="57" value="54" min="46" max="64"></cx-band>              row size, 116 wide; w="…" to change
   <cx-band size="hero" w="140" lo="70" hi="84" value="78" min="50" max="100" labels></cx-band>
   <cx-dayline now="19:40" hr spans="asleep 00:00-06:52, off 16:05-16:40 ring off, workout 13:10-13:34 Walk"
       items="drink coffee 08:40 Coffee, dose pill 09:00 Dose, food restaurant 12:30 Lunch"></cx-dayline>
       compact (w="288"); size="tall" lens="12:30" scrolls under a lens, for a sheet. span = kind from-to [label];
       kinds asleep | off | workout (awake is everything else up to now). item = family icon time [label]
   <cx-shape kind="drink" icon="coffee" size="40"></cx-shape>     kind drink | food | dose | rest | feeling | mark
       (9-sided cookie, 4-sided cookie, pill, oval, flower, gem); on = logged or chosen; text="3" instead of icon
   <cx-chart type="line" data="55,54,56,53,54" lo="52" hi="57" labels="Thu,,,,,,Wed"></cx-chart>   band behind, dot on the latest
   <cx-chart type="cols" data="0,120,640,,," usual="100,300,500,400,300,200" mark="2" labels="00,06,12,18,24"></cx-chart>
   <cx-chart type="spark" data="3,4,3,5,6"></cx-chart>                            64 × 24
   <cx-chart type="lanes" from="23:00" to="07:00" data="light 23:18-00:10, deep 00:10-01:00, rem 01:00-01:30, awake 03:10-03:20"></cx-chart>
   <cx-chart type="stack" data="20,240,100,70" scale="stages"></cx-chart>         scale stages | zones
   <cx-chart type="week" data="55,54,56,53,54,55,54" lo="52" hi="57" labels="W,T,F,S,S,M,T"></cx-chart>
       every chart takes w and h (default 288 wide) and min, max; an empty item in data is a gap
   <cx-toolbar tab="today"></cx-toolbar>      today | sleep | activity | body | trends. Last element of a tab's fragment

   COMPONENTS (classes, kit.css)
   <header class="cx-appbar"><h1>Today</h1><button class="cx-ib tonal"><i class="cx-ic">settings</i></button><p>Tue 22 December · synced 19:32</p></header>
   <header class="cx-appbar back"><button class="cx-ib"><i class="cx-ic">arrow_back</i></button><h1>Ring</h1></header>
   <i class="cx-ic">bedtime</i>               Material Symbols Rounded by name; .fill, .s (20), .xs (18)
   <button class="cx-ib tonal">…</button>     icon button: plain, .tonal, .filled
   <div class="cx-group"><button class="sel">Heart</button><button>Stress</button><button>Mind</button></div>
   <nav class="cx-days"><button><cx-ring size="28" value="74" nodot></cx-ring>Mon</button>
       <button class="sel"><cx-ring size="28" value="82"></cx-ring>Tue</button></nav>      seven; only today has the dot
   <section class="cx-card">…</section>        .high one tone up · .em primary container · .em2 secondary container · .line = the card is one row (lead, .cx-row-t, chevron)
       inside: <div class="cx-card-h"><h2 class="cx-title-m cx-em">My day</h2><span class="cx-sub">3 logged</span></div>,
       <div class="cx-card-f">text + button</div>, a nested .cx-card (raised, 16 corners), a .cx-list (plain rows)
   <div class="cx-duo"><div class="cx-card">ring + <div>lines</div></div><div class="cx-card">…</div></div>
   <h2 class="cx-sec">Vitals<span>thick is your usual</span></h2>
   <div class="cx-hero"><cx-ring …></cx-ring><div class="cx-hero-t"><h2 class="cx-headline-m cx-em">Steady</h2><p>…</p><cx-band size="hero" …></cx-band><span class="cx-label-m cx-sub">usual 70–84</span></div></div>
   <div class="cx-list"><div class="cx-row"> lead · text · trail </div>…</div>
       lead:  <span class="cx-lead"><i class="cx-ic">sync</i></span> or a <cx-shape> or nothing
       text:  <div class="cx-row-t"><b>Resting heart rate</b><span>In your usual · 52–57</span></div>
       trail: <span class="cx-row-v">54<small>bpm</small></span> · <div class="cx-row-b">value + <cx-band></div> ·
              <i class="cx-ic">chevron_right</i> · <span class="cx-switch on"></span>
   <button class="cx-btn filled">Fill in</button>     .filled (one per screen) | .tonal | .text; .wide; may hold a .cx-ic
   <div class="cx-chips"><button class="cx-chip sel">A walk</button><button class="cx-chip">No</button></div>
   <span class="cx-tag"><i class="cx-ic">smartphone</i>phone</span>
   <p class="cx-foot">Ring R09 · synced 19:32 · 14 of 14 nights in your baseline</p>
   <i class="cx-c">c.</i>78                   the circa prefix, no space after it. Measured values are bare
   <span class="cx-val">54<small>bpm</small></span>      value with unit
   <span class="cx-fig">78</span>             hero numeral: .l 57, default 45, .m 32, .s 22, .xs 17
   <div class="cx-tiles"><button class="cx-tile on"><cx-shape kind="food" icon="restaurant" size="48" on></cx-shape>Meal</button>…</div>   .three, .five
   <div class="cx-expand"><div data-cx-toggle>…</div><div class="cx-more">opens in place</div></div>   add #open to the URL to open all
   <div class="cx-group"><button class="sel" data-cx-show="body:0">Heart</button><button data-cx-show="body:1">Stress</button></div>
       <div data-cx-panel="body:0">…</div><div data-cx-panel="body:1" hidden>…</div>     segments and pushed pages: any element with
       data-cx-show switches the panels of that name in both frames; #open shows every panel stacked
   <div class="cx-under">screen behind</div><div class="cx-scrim"></div><section class="cx-sheet"><header class="cx-sheet-h">…</header>…</section>
   Type: .cx-display-l/m/s .cx-headline-l/m/s .cx-title-l/m/s .cx-body-l/m/s .cx-label-l/m/s, .cx-em (emphasized), .cx-sub (secondary)
   Colour: var(--md-primary) and every other Material role; --cx-bg (set by each surface), --cx-track, --cx-band,
   --cx-mid, --cx-z1…4. Never a colour literal: all four wallpapers must work. */
(() => {
'use strict';
const P = 'var(--md-primary)', TR = 'var(--cx-track)', BAND = 'var(--cx-band)', BG = 'var(--cx-bg)', OUT = 'var(--md-outline)';
const STAGE = { awake: OUT, rem: 'var(--md-tertiary)', light: 'var(--cx-mid)', deep: P };
const f = n => Math.round(n * 10) / 10;
const tm = s => { const [h, m] = String(s).split(':').map(Number); return h + (m || 0) / 60; };
const hm = h => { const t = Math.round(h * 60); return String(Math.floor(t / 60) % 24).padStart(2, '0') + ':' + String(t % 60).padStart(2, '0'); };
const ss = t => { t = Math.min(1, Math.max(0, t)); return t * t * (3 - 2 * t); };
const num = (el, n, d) => el.hasAttribute(n) && el.getAttribute(n) !== '' ? parseFloat(el.getAttribute(n)) : d;
const list = (el, n) => (el.getAttribute(n) || '').split(',').map(s => s.trim());
const nums = (el, n) => list(el, n).map(s => s === '' ? null : parseFloat(s));
const esc = s => String(s).replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
const svg = (w, h, body, label, cls = '') => `<svg class="${cls}" width="${f(w)}" height="${f(h)}" viewBox="0 0 ${f(w)} ${f(h)}" ${label ? `role="img" aria-label="${esc(label)}"` : 'aria-hidden="true"'}>${body}</svg>`;
const text = (x, y, s, anchor = 'middle', cls = '') => `<text class="cx-t ${cls}" x="${f(x)}" y="${f(y)}" text-anchor="${anchor}">${esc(s)}</text>`;
const dot = (x, y, r, halo = 2.5) => `<circle cx="${f(x)}" cy="${f(y)}" r="${f(r + halo)}" fill="${BG}"/><circle class="cx-dot" cx="${f(x)}" cy="${f(y)}" r="${f(r)}" fill="${P}"/>`;

/* The usual swell: a hairline that thickens between xa and xb, with tapered ends. */
function swell(xa, xb, y, th, fill, extra = '') {
  const e = Math.max(6, th * 1.3), up = [], dn = [];
  for (let x = xa - e / 2; x <= xb + e / 2 + .01; x += 1) {
    const h = 1 + (th / 2 - 1) * ss((x - xa + e / 2) / e) * ss((xb + e / 2 - x) / e);
    up.push(f(x) + ' ' + f(y - h)); dn.unshift(f(x) + ' ' + f(y + h));
  }
  return `<path d="M${up.join('L')}L${dn.join('L')}Z" fill="${fill}" ${extra}/>`;
}

/* ---- The open ring: starts at 1 o'clock, runs anticlockwise over 300°; the upper right 60° never fills. ---- */
function ring(o) {
  const s = o.size, W = o.icon ? s * .115 : Math.max(3, s * .09), D = W * (o.icon ? .62 : .58), tw = s < 40 ? 1.5 : 2;
  const c = s / 2, R = c - Math.max(W / 2, D) - 1, deg = px => px / R * 57.2958, col = o.icon ? 'currentColor' : P;
  const xy = a => { const t = (30 - a) * Math.PI / 180; return [c + R * Math.sin(t), c - R * Math.cos(t)]; };
  const arc = (a, b) => `M${xy(a).map(f).join(' ')}A${f(R)} ${f(R)} 0 ${b - a > 180 ? 1 : 0} 0 ${xy(b).map(f).join(' ')}`;
  const hair = (a, b, stroke, more = '') => b - a > 1 ? `<path d="${arc(a, b)}" fill="none" stroke="${stroke}" stroke-width="${tw}" stroke-linecap="round" ${more}/>` : '';
  if (o.state === 'empty') return hair(0, 300, OUT);
  if (o.state === 'loading') {
    const L = R * 300 / 57.2958, g = Math.max(10, L * .16);
    return hair(0, 300, OUT, `class="cx-sync" style="--cx-from:${f(L + g)}px" stroke-dasharray="${f(L)} ${f(g)}" stroke-dashoffset="${f(L * .42)}"`);
  }
  const aV = Math.max(0, Math.min(100, o.value)) * 3, [dx, dy] = xy(aV);
  let gap = W * ({ solid: .5, fair: 1.3, rough: 2.4 }[o.conf] || .5);
  if (o.state === 'learning') gap = W * (4.6 - 2.2 * Math.min(14, o.n || 0) / 14);
  const aE = o.nodot ? aV : aV - deg(D + gap + W / 2);
  let h = o.icon ? '' : hair(aV + deg(o.nodot ? W / 2 + 4 : D + 4), 300, TR, 'class="cx-rest"');
  if (aE > .5) h += `<path class="cx-arc" style="--cx-len:${f(R * aE / 57.2958)}px" d="${arc(0, aE)}" fill="none" stroke="${col}" stroke-width="${f(W)}" stroke-linecap="round"/>`;
  if (!o.nodot) h += `<circle class="cx-dot" cx="${f(dx)}" cy="${f(dy)}" r="${f(D)}" fill="${col}"/>`;
  return h;
}
class Ring extends HTMLElement {
  static observedAttributes = ['value', 'conf', 'state', 'n'];
  connectedCallback() {
    if (!this._mid) { this._mid = document.createElement('span'); this._mid.className = 'cx-mid'; this._mid.append(...this.childNodes); this.append(this._mid); }
    this.draw(this.hasAttribute('settle'));
  }
  attributeChangedCallback() { if (this._mid) this.draw(false); }
  draw(settle) {
    const icon = this.hasAttribute('icon'), size = num(this, 'size', icon ? 24 : 56);
    this.querySelector(':scope>svg')?.remove();
    this.insertAdjacentHTML('afterbegin', svg(size, size, ring({ size, icon, value: num(this, 'value', 0), conf: this.getAttribute('conf'),
      state: this.getAttribute('state'), n: num(this, 'n', 0), nodot: this.hasAttribute('nodot') }), this.getAttribute('label'), settle ? 'cx-settle' : ''));
  }
}

/* ---- The usual band ---- */
class Band extends HTMLElement {
  connectedCallback() {
    const hero = this.getAttribute('size') === 'hero', w = num(this, 'w', hero ? 180 : 116), th = hero ? 14 : 9, r = hero ? 6 : 4.5;
    const lo = num(this, 'lo', 0), hi = num(this, 'hi', 0), span = (hi - lo) || 1, min = num(this, 'min', lo - span * 1.2), max = num(this, 'max', hi + span * 1.2);
    const pad = r + 3, x = v => pad + (Math.min(max, Math.max(min, v)) - min) / (max - min) * (w - 2 * pad), y = hero ? 13 : 10;
    let h = `<line x1="${pad - r}" x2="${w - pad + r}" y1="${y}" y2="${y}" stroke="${BAND}" stroke-width="2" stroke-linecap="round"/>` + swell(x(lo), x(hi), y, th, BAND);
    if (this.hasAttribute('value')) h += dot(x(num(this, 'value', 0)), y, r);
    const lab = this.hasAttribute('labels');
    if (lab) h += text(x(lo), y + 24, this.getAttribute('lo')) + text(x(hi), y + 24, this.getAttribute('hi'));
    this.innerHTML = svg(w, (hero ? 26 : 20) + (lab ? 14 : 0), h, this.getAttribute('label'));
  }
}

/* ---- Material shapes ---- */
function shapePath(kind, cx, cy, r) {
  const polar = fn => { const p = []; for (let i = 0; i < 144; i++) { const t = i / 144 * 2 * Math.PI, q = r * fn(t); p.push(f(cx + q * Math.sin(t)) + ' ' + f(cy - q * Math.cos(t))); } return 'M' + p.join('L') + 'Z'; };
  const rot = (a, d) => `<g transform="rotate(${a} ${f(cx)} ${f(cy)})">${d}</g>`;
  switch (kind) {
    case 'drink': return `<path d="${polar(t => .945 + .055 * Math.cos(9 * t))}"/>`;                                     // Cookie9Sided
    case 'food': return `<path d="${polar(t => .87 + .13 * Math.cos(4 * (t - Math.PI / 4)))}"/>`;                          // Cookie4Sided
    case 'dose': return rot(-45, `<rect x="${f(cx - r)}" y="${f(cy - r * .66)}" width="${f(2 * r)}" height="${f(r * 1.32)}" rx="${f(r * .66)}"/>`);   // Pill
    case 'rest': return rot(-45, `<ellipse cx="${f(cx)}" cy="${f(cy)}" rx="${f(r)}" ry="${f(r * .68)}"/>`);              // Oval
    case 'feeling': return `<path d="${polar(t => .74 + .26 * Math.pow(Math.abs(Math.cos(4 * t)), .62))}" stroke-linejoin="round"/>`;   // Flower
    default: {                                                                                                          // Gem
      const v = [[0, -1], [.82, -.5], [.92, .34], [0, 1], [-.92, .34], [-.82, -.5]].map(([a, b]) => [cx + a * r, cy + b * r]), k = .3;
      let d = ''; v.forEach((p, i) => { const a = v[(i + 5) % 6], b = v[(i + 1) % 6], p1 = [p[0] + (a[0] - p[0]) * k, p[1] + (a[1] - p[1]) * k], p2 = [p[0] + (b[0] - p[0]) * k, p[1] + (b[1] - p[1]) * k];
        d += `${i ? 'L' : 'M'}${f(p1[0])} ${f(p1[1])}Q${f(p[0])} ${f(p[1])} ${f(p2[0])} ${f(p2[1])}`; });
      return `<path d="${d}Z"/>`;
    }
  }
}
class Shape extends HTMLElement {
  connectedCallback() {
    const s = num(this, 'size', 40), ic = this.getAttribute('icon'), tx = this.getAttribute('text');
    this.style.width = this.style.height = s + 'px';
    this.innerHTML = svg(s, s, `<g fill="var(--cx-sbg)">${shapePath(this.getAttribute('kind'), s / 2, s / 2, s / 2)}</g>`, this.getAttribute('label')) +
      (ic ? `<span><i class="cx-ic" style="font-size:${f(s * .5)}px">${esc(ic)}</i></span>` : tx ? `<span style="font-size:${f(s * .36)}px">${esc(tx)}</span>` : '');
  }
}

/* ---- The day line ---- */
class DayLine extends HTMLElement {
  connectedCallback() {
    const tall = this.getAttribute('size') === 'tall', now = tm(this.getAttribute('now') || '24:00'), cw = tall ? (this.clientWidth || 288) : num(this, 'w', 288);
    const spans = list(this, 'spans').map(s => { const m = s.match(/^(\w+)\s+([\d:]+)-([\d:]+)\s*(.*)$/); return m && { k: m[1], a: tm(m[2]), b: Math.min(now, tm(m[3])), t: m[4] }; }).filter(Boolean);
    const items = list(this, 'items').map(s => { const m = s.match(/^(\w+)\s+(\w+)\s+([\d:]+)\s*(.*)$/); return m && { k: m[1], ic: m[2], h: tm(m[3]), time: m[3], t: m[4] }; }).filter(Boolean).sort((a, b) => a.h - b.h);
    const of = k => spans.filter(s => s.k === k), asleep = of('asleep'), off = of('off'), work = of('workout');
    const pxh = tall ? 36 : (cw - 16) / 24, x0 = tall ? cw / 2 : 8, X = h => x0 + h * pxh, W = tall ? 24 * pxh + cw : cw;
    const r = tall ? 16 : 13, W1 = tall ? 14 : 10, W2 = tall ? 5 : 4, rd = tall ? 7 : 6, step = 2 * r + 4;

    // items that crowd each other climb: the earliest of a cluster sits highest, so its stem passes left of the others
    let maxLv = 0, cl = [];
    const close = () => { cl.forEach((it, i) => { it.lv = Math.min(2, cl.length - 1 - i); maxLv = Math.max(maxLv, it.lv); }); cl = []; };
    items.forEach(it => { it.x = X(it.h); const p = cl[cl.length - 1]; if (p && it.x - p.x < (tall ? 2 * r + 62 : 2 * r + 2)) it.x = Math.max(it.x, p.x + 7); else close(); cl.push(it); });
    close();
    const yL = (items.length ? 2 + 2 * r + maxLv * step + 10 : 2) + W1 / 2, lab = spans.some(s => s.t);
    const yT = yL + W1 / 2 + 14, hr = this.hasAttribute('hr'), yH = (lab ? yT + 10 : yL + W1 / 2 + 8), HH = hr ? (tall ? 52 : 30) : 0, yA = yH + HH + 15, H = yA + 5;
    let h = '';

    // the hours ahead, the waking day (thin, cut where the ring was off), the night, workouts
    if (now < 24) h += `<line x1="${f(X(now) + rd + 5)}" x2="${f(X(24))}" y1="${f(yL)}" y2="${f(yL)}" stroke="${TR}" stroke-width="2" stroke-linecap="round"/>`;
    let seg = [[X(0), X(now)]];
    off.forEach(o => { let a = X(o.a), b = X(o.b); if (b - a < 8) { const m = (a + b) / 2; a = m - 4; b = m + 4; } o.xa = a; o.xb = b;
      seg = seg.flatMap(([p, q]) => b <= p || a >= q ? [[p, q]] : [[p, a], [b, q]]).filter(([p, q]) => q - p > .5); });
    seg.forEach(([p, q]) => h += `<line x1="${f(p)}" x2="${f(q)}" y1="${f(yL)}" y2="${f(yL)}" stroke="${P}" stroke-width="${W2}"/>`);
    asleep.forEach(s => h += `<line x1="${f(X(s.a) + W1 / 2)}" x2="${f(X(s.b) - W1 / 2)}" y1="${f(yL)}" y2="${f(yL)}" stroke="${P}" stroke-width="${W1}" stroke-linecap="round"/>`);
    work.forEach(s => { let a = X(s.a), b = X(s.b); if (b - a < 8) { const m = (a + b) / 2; a = m - 4; b = m + 4; }
      h += `<line x1="${f(a)}" x2="${f(b)}" y1="${f(yL)}" y2="${f(yL)}" stroke="var(--md-tertiary)" stroke-width="${W1}"/>`; });
    spans.forEach(s => { if (s.t) h += text((X(s.a) + X(s.b)) / 2, yT, s.t); });

    // heart rate: low and even asleep, higher awake, a rise on each workout; broken where the ring was off
    if (hr) {
      const sw = t => Math.max(0, ...asleep.map(s => (s.a <= 0 ? 1 : ss((t - s.a + .25) / .5)) * ss((s.b + .25 - t) / .5)));
      const bpm = t => { const k = sw(t); let v = k * (53 + 2.5 * Math.sin(t * 1.7) + 1.5 * Math.sin(t * 5.3)) + (1 - k) * (71 + 5 * Math.sin(t * 1.3 + 1) + 3 * Math.sin(t * 4.1) + 2 * Math.sin(t * 11.7));
        work.forEach(w => { const m = (w.a + w.b) / 2, d = (w.b - w.a) / 2 + .1; v += 36 * Math.exp(-(((t - m) / d) ** 2)); }); return v; };
      let d = '', pen = false;
      for (let t = 0; t <= now + 1e-6; t += tall ? .08 : .14) {
        if (off.some(o => t > o.a && t < o.b)) { pen = false; continue; }
        d += (pen ? 'L' : 'M') + f(X(t)) + ' ' + f(yH + HH - Math.min(1, Math.max(0, (bpm(t) - 46) / 74)) * HH); pen = true;
      }
      h += `<path d="${d}" fill="none" stroke="${P}" stroke-width="1.5" stroke-linejoin="round" stroke-linecap="round"/>`;
    }

    // what you told it: shapes on stems
    items.forEach(it => {
      const cy = yL - W1 / 2 - 10 - r - it.lv * step, cx = it.x + r - 5, feel = it.k === 'feeling', thick = asleep.some(s => it.h >= s.a && it.h <= s.b);
      h += `<line x1="${f(it.x)}" x2="${f(it.x)}" y1="${f(cy)}" y2="${f(yL - (thick ? W1 : W2) / 2 - 2)}" stroke="${OUT}" stroke-width="1.5" stroke-linecap="round"/>` +
        `<g fill="var(--md-${feel ? 'tertiary' : 'secondary'})">${shapePath(it.k, cx, cy, r)}</g>` +
        `<text class="cx-ic" x="${f(cx)}" y="${f(cy)}" font-size="${f(r * 1.04)}" text-anchor="middle" dominant-baseline="central" fill="var(--md-on-${feel ? 'tertiary' : 'secondary'})">${esc(it.ic)}</text>`;
      if (tall) h += text(cx + r + 6, cy - 2, it.t, 'start', 'b') + text(cx + r + 6, cy + 12, it.time, 'start');
    });

    // now, and the hours
    if (now < 24.01) h += dot(X(now), yL, rd);
    for (let t = 0; t <= 24; t += tall ? 2 : 6) h += text(X(t), yA, String(t).padStart(2, '0'));
    if (tall) for (let t = 0; t <= 24; t++) h += `<line x1="${f(X(t))}" x2="${f(X(t))}" y1="${f(yA - 15)}" y2="${f(yA - 12)}" stroke="${OUT}" stroke-width="1"/>`;

    const label = this.getAttribute('label') || 'The day, midnight to now';
    if (!tall) { this.innerHTML = svg(W, H, h, label); return; }
    const lens = tm(this.getAttribute('lens') || this.getAttribute('now') || '12:00');
    this.innerHTML = `<div class="cx-dl-scroll" tabindex="0">${svg(W, H, h, label)}</div><div class="cx-lens" style="height:${f(yA - 14)}px"><b>${hm(lens)}</b></div>`;
    this.style.paddingTop = '14px';
    const sc = this.firstChild, pill = this.querySelector('.cx-lens b');
    this.querySelector('.cx-lens').style.top = '14px';
    sc.scrollLeft = lens * pxh;
    sc.addEventListener('scroll', () => { pill.textContent = hm(Math.min(24, Math.round(sc.scrollLeft / pxh * 12) / 12)); });
  }
}

/* ---- Small charts, drawn with the same stroke ---- */
class Chart extends HTMLElement {
  connectedCallback() {
    const type = this.getAttribute('type') || 'line', el = this, d = nums(this, 'data'), vals = d.filter(v => v != null);
    const labels = this.hasAttribute('labels') ? list(this, 'labels') : null, lb = labels ? 18 : 0;
    const lo = num(this, 'lo', null), hi = num(this, 'hi', null), all = vals.concat(lo ?? [], hi ?? []);
    const range = (pad = .12) => { const a = Math.min(...all), b = Math.max(...all), p = ((b - a) || 1) * pad; return [num(el, 'min', a - p), num(el, 'max', b + p)]; };
    const axis = (w, y, xa, xb) => labels ? labels.map((t, i) => t ? text(xa + i * (xb - xa) / Math.max(1, labels.length - 1), y, t, i === 0 ? 'start' : i === labels.length - 1 ? 'end' : 'middle') : '').join('') : '';
    const line = (pts, wd) => { let s = '', pen = false; pts.forEach(p => { if (!p) { pen = false; return; } s += (pen ? 'L' : 'M') + f(p[0]) + ' ' + f(p[1]); pen = true; });
      return `<path d="${s}" fill="none" stroke="${P}" stroke-width="${wd}" stroke-linejoin="round" stroke-linecap="round"/>`; };
    const last = pts => pts.filter(Boolean).pop();
    let w = num(this, 'w', 288), h, b = '';

    if (type === 'spark') {
      w = num(this, 'w', 64); h = num(this, 'h', 24); const [mn, mx] = range(.05);
      const pts = d.map((v, i) => v == null ? null : [3 + i * (w - 10) / Math.max(1, d.length - 1), 5 + (1 - (v - mn) / (mx - mn)) * (h - 10)]), e = last(pts);
      b = line(pts, 2) + (e ? dot(e[0], e[1], 3, 2) : '');
    } else if (type === 'line') {
      h = num(this, 'h', 96); const [mn, mx] = range(), xa = 8, xb = w - 10, yb = h - lb - 6, y = v => 8 + (1 - (v - mn) / (mx - mn)) * (yb - 8);
      const pts = d.map((v, i) => v == null ? null : [xa + i * (xb - xa) / Math.max(1, d.length - 1), y(v)]), e = last(pts);
      if (lo != null && hi != null) { const th = Math.max(6, y(lo) - y(hi)), yc = (y(lo) + y(hi)) / 2, t = Math.max(6, th * 1.3) / 2;
        b += `<g opacity=".38"><line x1="2" x2="${w - 2}" y1="${f(yc)}" y2="${f(yc)}" stroke="${BAND}" stroke-width="2" stroke-linecap="round"/>${swell(2 + t + 4, w - 2 - t - 4, yc, th, BAND)}</g>`; }
      b += line(pts, 2.5) + (e ? dot(e[0], e[1], 4.5) : '') + axis(w, h - 4, 2, w - 2);
    } else if (type === 'cols') {
      h = num(this, 'h', 96); const u = this.hasAttribute('usual') ? nums(this, 'usual') : null, mark = num(this, 'mark', -1);
      const mx = num(this, 'max', Math.max(...vals, ...(u || [])) || 1), n = d.length, slot = (w - 8) / n, cwd = Math.min(12, Math.max(4, slot * .62)), yb = h - lb - 4, top = 6;
      const x = i => 4 + slot * (i + .5), y = v => yb - v / mx * (yb - top);
      if (u) u.forEach((v, i) => { if (v > 0) { const hh = Math.max(cwd + 4, yb - y(v));   // the usual for this hour: a pale, wider column behind
        b += `<rect x="${f(x(i) - cwd / 2 - 2)}" y="${f(yb - hh)}" width="${f(cwd + 4)}" height="${f(hh)}" rx="${f(cwd / 2 + 2)}" fill="${BAND}" opacity=".38"/>`; } });
      d.forEach((v, i) => { if (v == null) return; const hh = Math.max(cwd, yb - y(v));
        b += v > 0 ? `<rect x="${f(x(i) - cwd / 2)}" y="${f(yb - hh)}" width="${f(cwd)}" height="${f(hh)}" rx="${f(cwd / 2)}" fill="${i === mark ? 'var(--md-tertiary)' : P}"/>`
          : `<circle cx="${f(x(i))}" cy="${f(yb - 2)}" r="2" fill="${OUT}"/>`; });
      b += axis(w, h - 4, 2, w - 2);
    } else if (type === 'lanes') {
      const names = ['awake', 'rem', 'light', 'deep'], lh = 18, from = tm(this.getAttribute('from') || '0'), to0 = tm(this.getAttribute('to') || '24'), to = to0 <= from ? to0 + 24 : to0;
      h = num(this, 'h', names.length * lh + 6 + lb); const xa = 44, xb = w - 4, x = t => xa + ((t < from ? t + 24 : t) - from) / (to - from) * (xb - xa);
      names.forEach((nm, i) => b += text(0, i * lh + lh / 2 + 6, nm === 'rem' ? 'REM' : nm[0].toUpperCase() + nm.slice(1), 'start') +
        `<line x1="${xa}" x2="${xb}" y1="${i * lh + lh / 2 + 2}" y2="${i * lh + lh / 2 + 2}" stroke="${TR}" stroke-width="1"/>`);
      list(this, 'data').forEach(s => { const m = s.match(/^(\w+)\s+([\d:]+)-([\d:]+)/); if (!m) return; const i = names.indexOf(m[1]), a = x(tm(m[2])), e = Math.max(a + 4, x(tm(m[3])));
        b += `<rect x="${f(a)}" y="${i * lh + lh / 2 - 3}" width="${f(e - a)}" height="10" rx="5" fill="${STAGE[m[1]]}"/>`; });
      b += axis(w, h - 4, xa, xb);
    } else if (type === 'stack') {
      h = num(this, 'h', 12 + lb); const zones = this.getAttribute('scale') === 'zones', fills = zones ? [1, 2, 3, 4].map(i => `var(--cx-z${i})`) : Object.values(STAGE);
      const sum = vals.reduce((a, v) => a + v, 0) || 1, gaps = (vals.length - 1) * 2; let x = 0;
      vals.forEach((v, i) => { const sw = Math.max(4, v / sum * (w - gaps)); b += `<rect x="${f(x)}" y="0" width="${f(sw)}" height="12" rx="${i === 0 || i === vals.length - 1 ? 6 : 3}" fill="${fills[i % 4]}"/>`; x += sw + 2; });
    } else if (type === 'week') {
      h = num(this, 'h', 48 + lb); const [mn, mx] = range(.25), yb = h - lb - 6, y = v => 6 + (1 - (v - mn) / (mx - mn)) * (yb - 6), n = d.length, x = i => 14 + i * (w - 28) / Math.max(1, n - 1);
      if (lo != null && hi != null) { const th = Math.max(8, y(lo) - y(hi)), yc = (y(lo) + y(hi)) / 2;
        b += `<line x1="2" x2="${w - 2}" y1="${f(yc)}" y2="${f(yc)}" stroke="${BAND}" stroke-width="2" stroke-linecap="round" opacity=".5"/>` + swell(14, w - 14, yc, th, BAND, 'opacity=".5"'); }
      d.forEach((v, i) => { if (v == null) return; b += i === n - 1 ? dot(x(i), y(v), 5) : `<circle cx="${f(x(i))}" cy="${f(y(v))}" r="4.5" fill="${BG}"/><circle cx="${f(x(i))}" cy="${f(y(v))}" r="3" fill="${P}"/>`; });
      b += axis(w, h - 4, 14, w - 14);
    }
    this.innerHTML = svg(w, h, b, this.getAttribute('label'));
  }
}

/* ---- Floating toolbar ---- */
class Toolbar extends HTMLElement {
  connectedCallback() {
    const tab = this.getAttribute('tab') || 'today';
    this.setAttribute('role', 'navigation');
    this.innerHTML = [['today', 'Today'], ['sleep', 'Sleep', 'bedtime'], ['activity', 'Activity', 'directions_walk'], ['body', 'Body', 'ecg_heart'], ['trends', 'Trends', 'show_chart']]
      .map(([k, l, ic]) => `<button ${k === tab ? 'aria-current="page"' : `aria-label="${l}"`}>${ic ? `<i class="cx-ic">${ic}</i>` : '<cx-ring icon value="100"></cx-ring>'}${k === tab ? l : ''}</button>`).join('');
  }
}

[['cx-ring', Ring], ['cx-band', Band], ['cx-shape', Shape], ['cx-dayline', DayLine], ['cx-chart', Chart], ['cx-toolbar', Toolbar]].forEach(([n, c]) => customElements.get(n) || customElements.define(n, c));

/* ---- Behaviour: expand in place, replay the settle ---- */
document.addEventListener('click', e => {
  const t = e.target.closest('[data-cx-toggle]'), box = t && t.closest('.cx-expand');
  if (box) box.classList.toggle('open');
  e.target.closest('cx-ring[settle]')?.draw(true);
  const go = e.target.closest('[data-cx-show]');
  if (go) {   // panels: data-cx-show="body:1" shows every data-cx-panel="body:1" and hides the other "body:" panels, in both frames
    const show = go.dataset.cxShow, name = show.split(':')[0];
    document.querySelectorAll(`[data-cx-panel^="${name}:"]`).forEach(p => { p.hidden = p.dataset.cxPanel !== show; });
    document.querySelectorAll(`.cx-group > [data-cx-show^="${name}:"]`).forEach(b => b.classList.toggle('sel', b.dataset.cxShow === show));
    if (!go.closest('.cx-group')) document.querySelectorAll('.cx-scroll').forEach(s => { s.scrollTop = 0; });   // a new page starts at its top
  }
});
if (location.hash === '#open') document.querySelectorAll('.cx-expand').forEach(b => b.classList.add('open'));
if (location.hash === '#open') document.querySelectorAll('[data-cx-panel]').forEach(p => { p.hidden = false; });   // every panel, stacked, for a screenshot

/* self-check: the ring keeps its opening at 100, and an empty ring has no dot */
console.assert(ring({ size: 150, value: 100 }).includes('cx-dot') && !ring({ size: 150, state: 'empty' }).includes('cx-dot'), 'cx-ring');
})();
