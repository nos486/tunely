// The page is the Tunely film, played by scrolling. The drawing of the arches, the tunnel, the ads and the
// stacked tunnels comes from the film; the phone is HTML with clips of the real app.
{
const $ = (s, el = document) => el.querySelector(s), $$ = (s, el = document) => [...el.querySelectorAll(s)];
const still = matchMedia('(prefers-reduced-motion:reduce)').matches;
document.documentElement.classList.add('js');

/* ---------- small tools ---------- */
const C = {bg:'#0B1016',surf:'#131A22',hi:'#1B2631',line:'#2A3642',ink:'#EEF3F7',mut:'#9AA8B5',cy:'#67E8F9',cy2:'#22D3EE',teal:'#0E7490',deep:'#0B3440',good:'#34D399',warn:'#FBBF24',bad:'#F87171',vio:'#A79BFA'};
const cl = (x, a = 0, b = 1) => x < a ? a : x > b ? b : x, lerp = (a, b, p) => a + (b - a) * p, pr = (t, a, d) => cl((t - a) / d);
const eo = x => 1 - (1 - x) ** 4, ei = x => x * x * x, eio = x => x < .5 ? 4 * x ** 3 : 1 - (2 - 2 * x) ** 3 / 2;
const back = x => 1 + 2.55 * (x - 1) ** 3 + 1.55 * (x - 1) ** 2;
const rnd = n => { const s = Math.sin(n * 127.1 + 311.7) * 43758.5453; return s - Math.floor(s); };
const hex = (h, a) => { const n = parseInt(h.slice(1), 16); return `rgba(${n >> 16},${n >> 8 & 255},${n & 255},${a})`; };
const mix = (a, b, p) => { const x = parseInt(a.slice(1), 16), y = parseInt(b.slice(1), 16); return '#' + [16, 8, 0].map(s => Math.round(lerp(x >> s & 255, y >> s & 255, p)).toString(16).padStart(2, '0')).join(''); };
const svg = n => `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="${ICONS[n]}"/></svg>`;
const P2 = {}; for (const k in ICONS) P2[k] = new Path2D(ICONS[k]);
$$('i[data-i]').forEach(e => e.innerHTML = svg(e.dataset.i));

/* ---------- drawing: g is the canvas in use ---------- */
let g;
class Pane {
  constructor(id) { this.cv = $(id); this.g = this.cv.getContext('2d'); this.w = this.h = 0; }
  begin() {
    const r = this.cv, w = r.clientWidth, h = r.clientHeight, d = Math.min(devicePixelRatio || 1, w < 820 ? 2 : 1.5);
    if (w !== this.w || h !== this.h || d !== this.d) { this.w = w; this.h = h; this.d = d; r.width = w * d; r.height = h * d; }
    g = this.g; g.setTransform(d, 0, 0, d, 0, 0); g.globalAlpha = 1; g.setLineDash([]); g.clearRect(0, 0, w, h); return this;
  }
}
const glows = {};
function glowS(c) {
  if (glows[c]) return glows[c];
  const s = document.createElement('canvas'); s.width = s.height = 128; const x = s.getContext('2d'), r = x.createRadialGradient(64, 64, 0, 64, 64, 64);
  [[0, .9], [.25, .35], [.6, .08], [1, 0]].forEach(k => r.addColorStop(k[0], hex(c, k[1]))); x.fillStyle = r; x.fillRect(0, 0, 128, 128); return glows[c] = s;
}
function glow(x, y, r, c, a = 1) { if (a <= .01 || r <= 0) return; const o = g.globalAlpha; g.globalAlpha = o * cl(a); g.globalCompositeOperation = 'lighter'; g.drawImage(glowS(c), x - r, y - r, 2 * r, 2 * r); g.globalAlpha = o; g.globalCompositeOperation = 'source-over'; }
const al = (a, f) => { if (a <= .004) return; const o = g.globalAlpha; g.globalAlpha = o * cl(a); f(); g.globalAlpha = o; };
const at = (x, y, s, f, r = 0) => { g.save(); g.translate(x, y); if (r) g.rotate(r); if (s !== 1) g.scale(Math.max(s, .001), Math.max(s, .001)); f(); g.restore(); };
function rr(x, y, w, h, r, fill, st, lw = 2) { w = Math.max(w, .01); h = Math.max(h, .01); g.beginPath(); g.roundRect(x, y, w, h, Math.max(0, Math.min(r, w / 2, h / 2))); if (fill) { g.fillStyle = fill; g.fill(); } if (st) { g.strokeStyle = st; g.lineWidth = lw; g.stroke(); } }
const font = (s, w, m) => m ? `500 ${s}px "JetBrains Mono",monospace` : `${w} ${s}px "Red Hat Display",system-ui,sans-serif`;
function tx(s, x, y, size, col, o = {}) { g.font = font(size, o.w || 600, o.m); g.textAlign = o.a || 'left'; g.textBaseline = 'middle'; g.fillStyle = col; g.fillText(s, x, y); }
const tw = (s, size, w) => { g.font = font(size, w); return g.measureText(s).width; };
function ico(n, x, y, s, col, lw = 2) { g.save(); g.translate(x - s / 2, y - s / 2); g.scale(s / 24, s / 24); g.strokeStyle = col; g.lineWidth = lw; g.lineCap = g.lineJoin = 'round'; g.stroke(P2[n]); g.restore(); }
function dot(x, y, c, r = 8, a = 1) { glow(x, y, r * 4.2, c, .8 * a); al(a, () => { g.fillStyle = mix(c, '#ffffff', .55); g.beginPath(); g.arc(x, y, r, 0, 7); g.fill(); }); }
const ring = (x, y, r, c, a, lw = 5) => al(a, () => { g.strokeStyle = c; g.lineWidth = lw; g.beginPath(); g.arc(x, y, Math.max(0, r), 0, 7); g.stroke(); });
// the arch of the logo. r is half its width; its legs go down by L
function arch(r, L, shut) { r = Math.max(r, .01); g.beginPath(); g.moveTo(-r, L); g.lineTo(-r, 0); g.arc(0, 0, r, Math.PI, 0); g.lineTo(r, L); if (shut) g.closePath(); }
function arches(t, x, y, col, a, n, sp, L) { for (let i = 0; i < n; i++) { const q = i + (t * .25) % 1, f = 1 - q / n; g.strokeStyle = hex(col, a * cl(f) * cl(q)); g.lineWidth = 2; g.save(); g.translate(x, y); arch(q * sp + 36, L); g.stroke(); g.restore(); } }
function logo(x, y, k, p) {
  const L1 = (18 + Math.PI * 9) * k, L2 = (16 + Math.PI * 4) * k; g.save(); g.translate(x, y); g.strokeStyle = '#fff'; g.lineWidth = 2 * k; g.lineCap = 'round';
  if (p > 0) { g.setLineDash([L1 * cl(p * 1.2), L1 * 2]); arch(9 * k, 9 * k); g.stroke(); }
  const q = cl(p * 1.4 - .4); if (q > 0) { g.setLineDash([L2 * q, L2 * 2]); g.beginPath(); g.moveTo(-4 * k, 9 * k); g.lineTo(-4 * k, k); g.arc(0, k, 4 * k, Math.PI, 0); g.lineTo(4 * k, 9 * k); g.stroke(); }
  g.restore();
}

/* ---------- the phone ---------- */
const phoneHTML = inner => `<div class="phone">${Array.from({length: 9}, (_, i) => `<div class="edge" style="transform:translateZ(${i * 2 - 18}px)"></div>`).join('')}<div class="face"><div class="glass">${inner}<div class="stat"><span>9:41</span><b></b></div></div></div></div>`;
const pose = (rig, x, y, w, ry, rx = 0, rz = 0) => { rig.style.setProperty('--w', w.toFixed(1) + 'px'); rig.style.transform = `translate3d(${x.toFixed(1)}px,${y.toFixed(1)}px,0) perspective(1500px)`; const b = rig.firstElementChild; b.style.transform = `rotateZ(${rz.toFixed(4)}rad) rotateX(${rx.toFixed(4)}rad) rotateY(${ry.toFixed(4)}rad)`; };
const play = v => { if (!still) v.play().catch(() => {}); };
const mouse = {x: 0, y: 0, tx: 0, ty: 0};
if (matchMedia('(hover:hover)').matches && !still) addEventListener('pointermove', e => { mouse.tx = e.clientX / innerWidth - .5; mouse.ty = e.clientY / innerHeight - .5; }, {passive: true});

/* ---------- opening: the apps around the phone, the door, the tunnel ---------- */
const APPS = [['#F59E0B', 'compass'], ['#E5484D', 'play'], ['#2AABEE', 'message-circle'], ['#8E4EC6', 'mail'], ['#2E8B57', 'landmark'], ['#E64980', 'shopping-bag'], ['#EA6A12', 'gamepad-2'], ['#12A594', 'music']];
const backPane = new Pane('#back'), front = new Pane('#front'), hero = $('.hero'), proto = $('.proto'), lis = $$('#protos li'), PROTO = lis.map(l => l.textContent.trim());
const hs = $('#hero-scene');
hs.innerHTML = `<div class="rig">${phoneHTML('<video class="on" muted loop playsinline preload="auto" src="media/graph.mp4" poster="media/connect.webp"></video>')}${APPS.map(a => `<div class="app" style="background:${a[0]}"><i>${svg(a[1])}</i></div>`).join('')}</div>`;
const hRig = hs.firstElementChild, hVid = $('video', hs), appEls = $$('.app', hs);
const T0 = .50, TS = .048;   // when the first protocol comes, and how long each one stays

function opening(p, t) {
  const {w: W, h: H} = backPane.begin(), small = W <= 820, cx = small ? W * .5 : W * .745, sv = innerHeight;
  const heroBottom = small ? hero.offsetTop + hero.offsetHeight : 0;
  const pw = small ? Math.min(W * .42, 230) : Math.min(H * .30, W * .2), Rx = small ? W * .4 : Math.min(W * .205, H * .46), Ry = small ? Math.min(W * .44, (sv - heroBottom) * .46) : H * .36;
  const cy = small ? Math.max(heroBottom + Ry + 34, sv * .72) : H * .54;
  const suck = ei(pr(p, .02, .12)), door = ei(pr(p, .13, .1)), door2 = ei(pr(p, .32, .11)), gone = door >= 1;
  hero.style.transform = `translateY(${-pr(p, .015, .1) * 130}px)`; hero.style.opacity = 1 - pr(p, .02, .08); hero.style.visibility = p > .1 ? 'hidden' : '';
  hs.style.visibility = gone ? 'hidden' : ''; if (gone !== hVid.paused && !still) gone ? hVid.pause() : play(hVid);
  if (!gone) {
    glow(cx, cy, Math.max(W, H) * .5, C.teal, .5); arches(t, cx, cy - pw * .4, C.cy, .13, 8, small ? 70 : 105, H);
    const s = small ? Math.max(46, pw * .3) : pw * .33;
    const pos = APPS.map((a, i) => { const an = i / 8 * 6.283 + t * .2 + .3 + suck * 2.4, z = Math.sin(an) * 190 * (1 - suck), k = 1500 / (1500 - z); return [Math.cos(an) * Rx * (1 - suck), Math.sin(an) * Ry * (1 - suck), z, k]; });
    pos.forEach((q, i) => {
      const X0 = cx + q[0] * q[3], Y0 = cy + q[1] * q[3], far = Math.max(W, H) * .5;
      for (let j = 0; j < (small ? 8 : 12); j++) {
        const ph = (t * .4 + j / 12 + rnd(i * 9 + j) * .2 + 1) % 1, a = rnd(i * 31 + j * 7) * 6.283, d = ph * far * (1 - suck), c = [C.cy, C.vio, C.warn, C.bad][(i + j) % 4], X = X0 + Math.cos(a + ph * .6) * d, Y = Y0 + Math.sin(a + ph * .6) * d;
        const dim = !small && X < W * .5 ? cl((X - W * .3) / (W * .2), .12) : small && Y < heroBottom ? .15 : 1;
        g.strokeStyle = hex(c, .45 * (1 - ph) * dim); g.lineWidth = 2; g.beginPath(); g.moveTo(X, Y); g.lineTo(X0 + Math.cos(a + ph * .6 - .05) * d * .82, Y0 + Math.sin(a + ph * .6 - .05) * d * .82); g.stroke();
        dot(X, Y, c, 3.6, (1 - ph) * cl(ph * 8) * dim);
      }
      const e = appEls[i]; e.style.setProperty('--s', s + 'px'); e.style.transform = `translate3d(${q[0]}px,${q[1]}px,${q[2]}px) scale(${1 - suck * .85})`; e.style.opacity = 1 - pr(suck, .85, .15);
    });
    pose(hRig, cx, cy, pw * (1 + suck * .25), -.42 + Math.sin(t * .5) * .16 + mouse.x * .5 + suck * .5, -mouse.y * .3, .03);
    glow(cx, cy, 40 + suck * pw * 2.4, C.cy, suck);
  }
  // the arch opens, like a door: first to teal and the logo, then to the tunnel
  front.begin(); const tun = pr(p, .32, .68);
  proto.style.visibility = door2 > .5 ? 'visible' : 'hidden';
  const R = (x, y) => Math.hypot(Math.max(x, W - x), y) * 1.04, lx = W / 2, ly = H * .33;
  if (door > 0 && door2 < 1) {
    g.save(); g.translate(cx, cy); arch(R(cx, cy) * door, H, true); g.restore(); g.save(); g.clip(); g.fillStyle = C.teal; g.fillRect(0, 0, W, H);
    const e = eo(pr(p, .17, .12)); for (let i = 0; i < 9; i++) { g.save(); g.translate(lx, ly); g.strokeStyle = `rgba(255,255,255,${.14 * (1 - i / 9)})`; g.lineWidth = 2; arch((110 + i * 78 + 8 * Math.sin(t * 1.4 - i * .5)) * e, H); g.stroke(); g.restore(); }
    const k = Math.min(W * .0195, H * .0145, 15); logo(lx, ly, k, pr(p, .175, .09));
    const S = k * 12.6, by = ly + k * 20.5; g.save(); g.beginPath(); g.rect(0, by - S * .62, W, S * 1.2); g.clip(); g.font = font(S, 800); g.letterSpacing = '-.03em'; g.textAlign = 'left'; g.textBaseline = 'middle'; g.fillStyle = '#fff';
    const wd = 'Tunely', full = g.measureText(wd).width; [...wd].forEach((c, i) => { const q = back(pr(p, .2 + i * .006, .035)); g.fillText(c, lx - full / 2 + g.measureText(wd.slice(0, i + 1)).width - g.measureText(c).width, by + (1 - q) * S * 1.3); }); g.restore();
    al(pr(p, .245, .03), () => ['Firewall, VPN, DNS and ad blocker', 'in one app. You pick the way.'].forEach((l, i) => tx(l, lx, by + S * .9 + i * k * 3.6, k * 2.75, '#E9FBFF', {w: 600, a: 'center'}))); g.restore();
  }
  if (door2 > 0) {
    const tx0 = W / 2, ty0 = H * (small ? .56 : .55), dr = R(lx, ly) * door2; g.save();
    if (door2 < 1) { g.translate(lx, ly); arch(dr, H, true); g.clip(); g.translate(-lx, -ly); }
    g.fillStyle = C.bg; g.fillRect(0, 0, W, H); tunnel((still ? 2 : t * .9 + tun * 34), tx0, ty0, Math.min(W * 1.25, H * 1.15) / 1080, W, H);
    const gr = g.createLinearGradient(0, 0, 0, H * .42); gr.addColorStop(0, hex(C.bg, .9)); gr.addColorStop(.6, hex(C.bg, .55)); gr.addColorStop(1, hex(C.bg, 0)); g.fillStyle = gr; g.fillRect(0, 0, W, H * .42);
    let now = -1;
    PROTO.forEach((s, i) => {
      const q = (p - T0 - i * TS) / TS; if (q <= -.12) return; if (q < 1 || i === 9) now = i; if (q >= 1.12 && i < 9) return;
      const a = pr(q, -.12, .2), b = i < 9 ? ei(pr(q, .72, .4)) : 0, sc = still ? 1 : lerp(.35, 1, back(a)) * (1 + cl(q) * .12) * (1 + b * 4), max = Math.min(W * .84, 860); let z = Math.min(W * .2, 190); z *= Math.min(1, max / tw(s, z, 800));
      al(a * (1 - b) ** 2, () => at(tx0, ty0, sc, () => { glow(0, 0, z * 2.2, C.cy2, .35); g.font = font(z, 800); g.letterSpacing = '-.025em'; g.textAlign = 'center'; g.textBaseline = 'middle'; g.lineJoin = 'round'; g.strokeStyle = hex(C.bg, .6); g.lineWidth = z * .1; g.strokeText(s, 0, 0); g.fillStyle = '#fff'; g.fillText(s, 0, 0); g.letterSpacing = '0px'; }));
    });
    lis.forEach((l, i) => { l.classList.toggle('lit', i <= now); l.classList.toggle('now', i === now); });
    g.restore();
  }
  return door > .5 && door2 < .5;
}
function tunnel(D, cx, cy, S) {
  const N = 26, path = z => [Math.sin((z + D) * .16) * 150 - Math.sin(D * .16) * 150, Math.cos((z + D) * .12) * 70 - Math.cos(D * .12) * 70];
  g.save(); g.translate(cx, cy); g.scale(S, S);
  glow(path(24)[0] * .5, path(24)[1] * .5, 430, C.cy2, .55);
  for (let n = N; n >= 0; n--) {
    const z = n - D % 1 + .25; if (z < .3) continue; const id = Math.floor(D) + n, k = 62 / z * 9, [ox, oy] = path(z), hot = id % 4 === 0, f = cl((N - z) / N) * cl((z - .3) * 3);
    g.save(); g.translate(ox * 3.5 / z, oy * 3.5 / z); g.strokeStyle = hot ? hex(C.cy, .95 * f) : hex('#1593B5', .95 * f); g.lineWidth = cl((hot ? 20 : 9) / z, 1.5, 34); arch(k, k, true); g.stroke();
    if (hot) { g.strokeStyle = hex(C.cy, .14 * f); g.lineWidth = cl(60 / z, 2, 90); g.stroke(); } g.restore();
  }
  for (let i = 0; i < 90; i++) {
    const a = Math.PI + rnd(i) * Math.PI, z0 = ((rnd(i + 50) * 22 - D * (1.3 + rnd(i + 9))) % 22 + 22) % 22 + .35, R = 533, pt = z => { const [ox, oy] = path(z); return [(ox * 3.5 + Math.cos(a) * R) / z, (oy * 3.5 + Math.sin(a) * R + (i % 3 ? 0 : R * .9)) / z]; };
    g.strokeStyle = hex([C.cy, C.good, C.vio, C.cy][i % 4], cl((22 - z0) / 16) * .9); g.lineWidth = cl(9 / z0, 1.2, 12); g.lineCap = 'round'; g.beginPath(); g.moveTo(...pt(z0)); g.lineTo(...pt(z0 + .9)); g.stroke();
  }
  g.restore();
}

/* ---------- the scenes with the phone ---------- */
const F = (...s) => `<svg class="flag" viewBox="0 0 30 21">${s.join('')}</svg>`, R3 = (a, b, c) => F(...[a, b, c].map((k, i) => `<path fill="${k}" d="M0 ${i * 7}h30v7H0z"/>`));
const FL = {de: R3('#111', '#D00', '#FFCE00'), nl: R3('#AE1C28', '#fff', '#21468B'), jp: F('<path fill="#fff" d="M0 0h30v21H0z"/><circle cx="15" cy="10.500" r="6" fill="#BC002D"/>'), gb: F('<path fill="#012169" d="M0 0h30v21H0z"/><path stroke="#fff" stroke-width="4" d="M0 0l30 21M30 0L0 21"/><path stroke="#C8102E" stroke-width="1.600" d="M0 0l30 21M30 0L0 21"/><path stroke="#fff" stroke-width="7" d="M15 0v21M0 10.500h30"/><path stroke="#C8102E" stroke-width="4" d="M15 0v21M0 10.500h30"/>')};
const B = (ic, s, side, y, o = {}) => ({html: `${ic ? `<i>${svg(ic)}</i>` : ''}<span>${s}</span>`, side, y, ...o});
const ms = (n, v, c, l, y) => ({html: `<span><small>${n}</small><strong>${v}</strong></span><span class="bars" style="display:flex">${[7, 13, 19, 25].map((h, k) => `<u class="${k < l ? 'f' : ''}" style="height:${h}px"></u>`).join('')}</span>`, side: 1, y, c, cls: 'card', from: 2.6, to: 4.5});
const ip = (f, n, a, y) => ({html: `${FL[f]}<span>${n}<span class="ip">${a}</span></span>`, side: 1, y, cls: 'card', from: 5.5, to: 9});
// tap: [time in the clip, x and y in % of the clip]. at: the moment shown while nothing may move. end: where the clip starts again
const SCENES = [
  {clip: 'connect', at: 4.2, tint: C.good, end: 6.2, tap: [[.8, 27.7, 15.7], [1.7, 72.3, 15.7]], ring: [2.6, C.good], badges: [{html: `${FL.de}<span class="ip" style="font-size:1em;color:inherit">198.51.100.24</span><small style="font-size:.95em">Germany</small>`, side: -1, y: 47, c: C.good, from: 3.2, to: 99}]},
  {clip: 'graph', at: 2, tint: C.teal, end: 3.4, loop: 1.9, badges: [B('gauge', 'Live speed', 1, 17, {from: 1.4, to: 99}), B('globe', 'Where it comes out', -1, 35, {from: 1.4, to: 99}), B('ban', 'What is blocked', 1, 72, {c: C.bad, from: 1.4, to: 99})]},
  {clip: 'profiles', at: 5, tint: C.vio, tap: [[1.2, 85.2, 3.4], [2.1, 50, 85.2]], ring: [2.15, C.vio], badges: [B('split', 'In Iran', -1, 22, {from: 0, to: 2.1}), B('split', 'Abroad', -1, 22, {c: C.vio, from: 2.2, to: 99})]},
  {clip: 'tests', at: 4, tint: C.good, tap: [[1.3, 69.2, 3.9], [2, 50, 85.1], [4.67, 69.2, 3.9], [5.27, 50, 93.1]], badges: [ms('Office server', '38 ms', C.good, 4, 17), ms('Frankfurt', '64 ms', C.good, 4, 31), ms('Amsterdam', '71 ms', C.good, 3, 45), ms('Tokyo', '684 ms', C.warn, 1, 59), ip('de', 'Germany', '198.51.100.24', 17), ip('nl', 'Netherlands', '192.0.2.80', 31), ip('gb', 'UK', '198.51.100.61', 45), ip('jp', 'Japan', '203.0.113.142', 59)]},
  {clip: 'live', at: 6.5, tint: C.bad, tap: [[5.7, 10.7, 85.2]], badges: [{html: 'Blocked', side: 0, y: 36, cls: 'stamp', from: 5.75, to: 99}]},
  {clip: 'rules', at: 4.5, tint: C.teal, tap: [[1, 81.2, 3.9], [1.8, 50, 12.8], [2.3, 72.8, 21.4], [3, 72.5, 30], [3.5, 37.8, 43.3], [4, 50, 97]], badges: [B('smartphone', 'This app', 1, 14, {from: 2.3, to: 99}), B('server', 'By this server', -1, 31, {from: 3, to: 99}), B('shield', 'Over this network', 1, 45, {from: 3.5, to: 99})]},
  {clip: 'dns', at: 3, tint: C.bad, end: 4.4, tap: [[.7, 87.5, 17.7]], fx: 'ads', badges: []},
  {clip: 'proxy', at: 2, tint: C.teal, ground: '#08262F', end: 5.8, fx: 'share', badges: [{html: '<span class="ip" style="font-size:1em">192.168.43.1 : 8080</span>', side: 0, y: 87}]},
];
const story = $('.story'), sPin = $('.pin', story), ss = $('#story-scene'), fx = new Pane('#fx'), arts = $$('article', story), dots = $('.dots');
arts.forEach(a => { const h = $('h2', a), s = h.textContent; h.setAttribute('aria-label', s); h.innerHTML = s.split(' ').map((w, i) => `<span class="w" aria-hidden="true"><span style="--n:${i}">${w}</span></span>`).join(' '); });
ss.innerHTML = `<div class="rig">${phoneHTML(SCENES.map(s => `<video muted loop playsinline preload="none" poster="media/${s.clip}.webp" data-src="media/${s.clip}.mp4"></video>`).join('') + '<div class="finger"></div>')}</div>`;
const rig = ss.firstElementChild, body = rig.firstElementChild, vids = $$('video', rig), finger = $('.finger', rig);
$('.glass', rig).append(finger);
SCENES.forEach((s, i) => {
  s.els = s.badges.map((b, j) => {
    const e = document.createElement('div'); e.className = 'badge ' + (b.cls || ''); e.innerHTML = b.html; e.style.top = b.y + '%'; e.style.setProperty('--d', j % 4 * .11 + 's'); if (b.c) e.style.setProperty('--c', b.c);
    if (b.side < 0) { e.style.left = 'var(--off)'; e.style.transformOrigin = '0 50%'; } else if (b.side > 0) { e.style.right = 'var(--off)'; e.style.transformOrigin = '100% 50%'; } else { e.style.left = '50%'; e.style.translate = '-50% 0'; }
    e.style.transform = 'translateZ(56px)'; body.append(e); return e;
  });
  const d = document.createElement('button'); d.type = 'button'; d.setAttribute('aria-label', arts[i].querySelector('h2').getAttribute('aria-label')); d.onclick = () => { scrollTo({top: story.offsetTop + (i + .3) / SCENES.length * (story.offsetHeight - innerHeight), behavior: still ? 'auto' : 'smooth'}); }; dots.append(d);
});
let cur = -1, since = 0;
const fetchClip = i => { const v = vids[i]; if (v && !v.src) { v.src = v.dataset.src; v.preload = 'auto'; } };
function enter(i, t) {
  cur = i; since = t; const s = SCENES[i]; fetchClip(i); fetchClip(i + 1);
  vids.forEach((v, j) => { v.classList.toggle('on', j === i); if (j !== i) v.pause(); });
  vids[i].currentTime = 0; play(vids[i]); if (still) vids[i].onloadeddata = () => { vids[i].currentTime = s.at; };
  arts.forEach((a, j) => { a.classList.toggle('on', j === i); a.classList.toggle('past', j < i); });
  [...dots.children].forEach((d, j) => j === i ? d.setAttribute('aria-current', 'true') : d.removeAttribute('aria-current'));
  sPin.style.setProperty('--tint', s.tint); sPin.style.setProperty('--ground', s.ground || '#0C141B');
}
function scenes(p, t, near) {
  if (!near) { if (cur >= 0) { vids[cur].pause(); cur = -1; } return; }
  const n = SCENES.length, f = cl(p * n, 0, n - .001), k = Math.floor(f), m = k < n - 1 ? pr(f - k, .74, .26) : 0, i = m > .5 ? k + 1 : k;
  if (i !== cur) enter(i, t);
  const s = SCENES[i], v = vids[i]; if (!still && v.paused && v.readyState > 1) play(v);
  if (s.end && v.currentTime > s.end) v.currentTime = s.loop || 0;
  const vt = still ? s.at : v.currentTime, {w: W, h: H} = fx.begin(), small = W <= 820, sv = innerHeight;
  const e = eio(m), dir = j => j % 2 ? -1 : 1, sd = lerp(dir(k), dir(Math.min(k + 1, n - 1)), e);
  let pw, x, y;
  if (small) { const top = 80 + Math.max(arts[i].offsetHeight, 190) + 22; pw = Math.min(W * .6, 330, (sv - top) * .56); x = W / 2 + Math.sin(e * 6.283) * W * .5; y = top + pw * 1.045; }
  else { pw = Math.min(H * .4, W * .27); x = W * .5 + sd * W * .215; y = H * .53; }
  const hid = Math.sin(m * Math.PI), spin = (m > .5 ? -1 : 1) * hid * 1.25 * (still ? 0 : 1) * dir(k), inn = eo(pr(p * n, -.35, .5));
  rig.style.setProperty('--off', small ? Math.max(-(W - pw) / 2 + 12, -pw * .3) + 'px' : -pw * .34 + 'px');
  pose(rig, x, y + (1 - inn) * H * .3, pw, spin - sd * (small ? .16 : .3) * (1 - hid) + Math.sin(t * .8) * .05 + mouse.x * .3, -mouse.y * .2 + Math.sin(t * .6) * .02, sd * .02);
  sPin.style.setProperty('--gx', (x / W * 100).toFixed(1) + '%');
  s.badges.forEach((b, j) => s.els[j].classList.toggle('show', m < .35 || m > .8 ? vt >= (b.from || 0) && vt < (b.to ?? 99) && (t - since > .35 || still) : false));
  SCENES.forEach((o, j) => { if (j !== i) o.els.forEach(q => q.classList.remove('show')); });
  let on = 0; for (const q of s.tap || []) { const a = pr(vt, q[0] - .3, .25), b = pr(vt, q[0] + .15, .25); if (a > 0 && b < 1) { on = a * (1 - b); finger.style.left = q[1] + '%'; finger.style.top = 3.95 + q[2] * .9605 + '%'; finger.style.scale = lerp(1.7, 1, eo(a)) * (1 - .2 * Math.exp(-(((vt - q[0]) / .06) ** 2))); } } finger.style.opacity = still ? 0 : on;
  arches(t, x, y - pw * .3, s.tint, .15, 8, small ? 74 : 118, H);
  const A = 1 - hid;
  if (s.ring && vt > s.ring[0]) for (let j = 0; j < 3; j++) { const q = pr(vt, s.ring[0] + j * .16, 1.1); if (q > 0 && q < 1) ring(x, y - pw * .3, pw * .4 + pw * 1.7 * eo(q), s.ring[1], .7 * (1 - q) * A, 6 * (1 - q) + 1); }
  if (s.fx === 'ads') ads(x, y, pw, t, A, vt, small); if (s.fx === 'share') share(x, y, pw, t, A, t - since, small, W);
}
const AD = ['AD', '50% OFF', 'You won!', 'Tracker', 'AD', 'Click here', 'Tracker', 'Play now'], ADC = ['#B45309', '#C02667', '#8E4EC6', '#C2500A'];
function ads(x, y, w, t, A, vt, small) {
  const pad = small ? 12 : 24, rx = w / 2 + pad, ry = w * 1.045 + pad, up = eo(pr(vt, .7, .4)); if (up <= 0) return;
  al(A * up, () => { rr(x - rx, y - ry, 2 * rx, 2 * ry, w * .137 + pad, null, hex(C.cy, .16), 16); rr(x - rx, y - ry, 2 * rx, 2 * ry, w * .137 + pad, null, C.cy, 3);
    const z = small ? 17 : 27, run = small ? 170 : 420;
    for (let i = 0; i < 8; i++) {
      const T = (still ? 1.32 : t) * .42 + i / 8, id = Math.floor(T), q = T % 1, side = (i + id) % 2 ? 1 : -1, s = AD[(i + id * 3) % 8], c = ADC[(i + id) % 4], wd = tw(s, z, 900) + z * 1.3, y1 = y + ry * lerp(-.82, .7, rnd(i * 5 + id * 3)), wall = x + side * rx, hit = wall + side * wd / 2;
      if (q < .55) { const a = (q / .55) ** 2; al(cl(q * 8), () => at(lerp(hit + side * run, hit, a), lerp(y1 - 70 * side, y1, a), 1, () => { rr(-wd / 2, -z * 1.05, wd, z * 2.1, z * .5, c); tx(s, 0, 1, z, '#fff', {w: 900, a: 'center'}); }, side * (1 - a) * .4)); }
      else { const b = (q - .55) / .45; al(1 - b, () => { for (let k = 0; k < 9; k++) { const an = k / 9 * 6.28 + i, d = eo(b) * (z * 2.6 + rnd(k + i) * z * 3); at(hit + Math.cos(an) * d + side * b * 40, y1 + Math.sin(an) * d + b * b * 110, 1, () => rr(-z * .35, -z * .25, z * .7, z * .5, 3, mix(c, C.bad, .4)), an + b * 5); } ring(wall, y1, z + z * 3.4 * eo(b), C.cy, 1, 5 * (1 - b) + .5); }); }
    } });
}
function share(x, y, w, t, A, u, small, W) {
  const o = small ? W / 2 - 44 : w * .5 + w * .42, s = small ? 66 : w * .32, ey = small ? [-.62, -.04] : [-.72, .5];
  al(A, () => [['tv', 'TV', -1, 0], ['laptop', 'Laptop', 1, 0], ['gamepad-2', 'Console', -1, 1], ['tablet', 'Tablet', 1, 1]].forEach((d, i) => {
    const e = still ? 1 : back(pr(u, .3 + i * .18, .5)), X = x + d[2] * o, Y = y + w * 1.045 * ey[d[3]]; if (e <= 0) return;
    g.strokeStyle = hex(C.good, .9); g.lineWidth = 3; g.beginPath(); g.moveTo(X, Y); g.lineTo(lerp(X, x, cl(e)), lerp(Y, y, cl(e))); g.stroke();
    for (let j = 0; j < 4; j++) { const q = (t * .7 + j / 4 + i * .2) % 1; dot(lerp(X, x, q), lerp(Y, y, q), C.good, small ? 4 : 5.5, cl(e)); }
    at(X, Y, e, () => { rr(-s / 2, -s / 2, s, s, s * .24, C.deep, C.good, 3); ico(d[0], 0, -s * .1, s * .46, C.ink, 1.9); tx(d[1], 0, s * .31, Math.max(12, s * .17), C.ink, {w: 700, a: 'center'}); });
  }));
}

/* ---------- a tunnel inside a tunnel ---------- */
const stackPane = new Pane('#stack');
function stack(p, t) {
  const {w: W, h: H} = stackPane.begin(), VW = 900, k = Math.min(W / VW, H / 900, 1.05), VH = H / k; g.translate((W - VW * k) / 2, 0); g.scale(k, k);
  const u = still ? 5 : p * 4.6, x = 150, Y0 = 80, ys = [VH * .33, VH * .56, VH * .79], yE = VH - 70, G = [.15, 1.05, 1.95];
  const L = [{w: 236, c: C.vio, n: 'Office server', k: 'SSH'}, {w: 158, c: C.good, n: 'Amsterdam', k: 'VLESS', f: ['#AE1C28', '#fff', '#21468B']}, {w: 84, c: C.cy, n: 'Frankfurt', k: 'VLESS', f: ['#111', '#D00', '#FFCE00']}];
  glow(x, VH / 2, VH * .6, C.teal, .3);
  L.forEach((T, i) => {
    const q = eio(pr(u, G[i], .8)); if (q <= 0) return; const y1 = Y0 + 70, y2 = lerp(y1, ys[i], q), gr = g.createLinearGradient(x - T.w / 2, 0, x + T.w / 2, 0); [[0, .42], [.3, .1], [.7, .1], [1, .42]].forEach(s => gr.addColorStop(s[0], hex(T.c, s[1])));
    rr(x - T.w / 2, y1, T.w, y2 - y1, 26, mix(C.bg, C.surf, .6)); rr(x - T.w / 2, y1, T.w, y2 - y1, 26, gr, hex(T.c, .95), 4);
    for (let n = 0; n < 14; n++) { const yy = y1 + (n * 70 + t * 90) % 980; if (yy < y2 - 14) { g.strokeStyle = hex(T.c, .25); g.lineWidth = 2.5; g.beginPath(); g.ellipse(x, yy, T.w / 2 - 4, T.w * .07, 0, 0, Math.PI); g.stroke(); } }
    if (q < 1) glow(x, y2, T.w, T.c, .8);
    const e = eo(pr(u, G[i] + .5, .4)); al(e, () => {
      const cx = 372 + (1 - e) * 90, y = ys[i] - 26; g.strokeStyle = hex(T.c, .9); g.lineWidth = 4; g.beginPath(); g.moveTo(x + T.w / 2, y); g.lineTo(cx, y); g.stroke(); rr(cx, y - 62, 500, 124, 30, C.hi, hex(T.c, .75), 3);
      if (T.f) { g.save(); g.beginPath(); g.roundRect(cx + 32, y - 22, 62, 44, 7); g.clip(); T.f.forEach((c, n) => { g.fillStyle = c; g.fillRect(cx + 32, y - 22 + n * 14.7, 62, 15.5); }); g.restore(); } else ico('server', cx + 62, y, 54, T.c);
      tx(T.n, cx + 118, y - 21, 43, C.ink, {w: 800}); tx(T.k, cx + 118, y + 27, 33, T.c, {w: 700});
    });
  });
  rr(x - 66, Y0 - 56, 132, 132, 34, C.cy); ico('smartphone', x, Y0 + 10, 80, C.bg); tx('Your phone', x + 100, Y0 + 10, 43, C.ink, {w: 800});
  const w = back(pr(u, 2.85, .4)); if (w > 0) {
    g.strokeStyle = hex(C.cy, .7 * cl(w)); g.lineWidth = 5; g.lineCap = 'round'; g.setLineDash([4, 16]); g.lineDashOffset = -t * 60; g.beginPath(); g.moveTo(x, ys[2] + 8); g.lineTo(x, yE - 64); g.stroke(); g.setLineDash([]);
    at(x, yE, w, () => { g.fillStyle = C.hi; g.beginPath(); g.arc(0, 0, 58, 0, 7); g.fill(); g.strokeStyle = C.cy; g.lineWidth = 4; g.stroke(); ico('globe', 0, 0, 68, C.cy); });
    al(cl(w), () => { tx('Sites see Germany', x + 100, yE - 24, 43, C.ink, {w: 800}); tx('198.51.100.24', x + 100, yE + 26, 33, C.cy, {m: 1}); });
    // each server takes off one layer
    for (let j = 0; j < 4; j++) { const v = (t * .3 + j / 4) % 1, yy = lerp(Y0 + 90, yE - 60, v); al(cl(w), () => { L.forEach((T, i) => { const past = (yy - ys[i]) / 90, s = 20 + (2 - i) * 13; if (past < 0) rr(x - s, yy - s, 2 * s, 2 * s, 11, null, T.c, 5); else if (past < 1) al(1 - past, () => { const z = s + 90 * eo(past); rr(x - z, ys[i] - z, 2 * z, 2 * z, 11 + 30 * past, null, T.c, 5 * (1 - past) + 1); }); }); dot(x, yy, C.cy, 11); }); }
  }
}

/* ---------- pictures of the app ---------- */
const TABS = [['Simple', 'simple', 'simple', 'one button to connect, and switches for ads, Iran direct and secure DNS'], ['Home', 'home', 'home', 'the switches of the firewall and the VPN, and a graph of the way that each app takes'], ['Rules', 'rules', 'rules', 'all rules of the firewall in one list'], ['Live requests', 'live', 'live', 'each request with its app and the way it took'], ['Apps', 'apps', 'apps', 'groups of apps and where each one goes'], ['Proxy', 'proxy', 'proxy', 'the traffic of the proxy and the devices that use it']];
const tabs = $('.tabs'), mac = $('#mac'), droid = $('#droid');
TABS.forEach((T, i) => { const b = document.createElement('button'); b.type = 'button'; b.role = 'tab'; b.setAttribute('role', 'tab'); b.textContent = T[0]; b.id = 'tab-' + T[1]; b.setAttribute('aria-controls', 'desk'); b.onclick = () => pick(i); tabs.append(b); });
function pick(i, first) {
  const T = TABS[i]; [...tabs.children].forEach((b, j) => { b.setAttribute('aria-selected', j === i); b.tabIndex = j === i ? 0 : -1; }); $('#desk').setAttribute('aria-labelledby', 'tab-' + T[1]);
  if (first) return; for (const [e, s, n] of [[mac, 'mac', 'a computer'], [droid, 'android', 'Android']]) { e.src = `media/${s}-${T[1]}.webp`; e.alt = `Tunely on ${n}: ${T[3]}`; e.classList.remove('swap'); void e.offsetWidth; e.classList.add('swap'); }
}
tabs.onkeydown = e => { const d = {ArrowRight: 1, ArrowLeft: -1}[e.key]; if (!d) return; const i = [...tabs.children].indexOf(document.activeElement), n = (i + d + TABS.length) % TABS.length; pick(n); tabs.children[n].focus(); };
pick(1, true);

/* ---------- download ---------- */
const ua = navigator.userAgent, os = /android/i.test(ua) ? 'android' : /iphone|ipad/i.test(ua) || /mac/i.test(ua) && navigator.maxTouchPoints > 1 ? '' : /win/i.test(ua) ? 'windows' : /mac/i.test(ua) ? 'mac' : /linux|x11/i.test(ua) ? 'linux' : '';
if (os) { const d = $(`[data-os=${os}]`); d.classList.add('mine'); d.parentNode.prepend(d); if (innerWidth > 820) $('#get span').textContent = 'Download for ' + $('h3', d).textContent; if (os === 'android' || os === 'windows') $('#get').href = $('.btn', d).href; }
const film = $('#film'), fv = $('video', film);
$('#watch').onclick = () => { film.showModal(); fv.play().catch(() => {}); }; $('#shut').onclick = () => film.close(); film.onclose = () => fv.pause(); film.onclick = e => { if (e.target === film) film.close(); };

/* ---------- scrolling ---------- */
const open = $('.open'), chain = $('.chain'), desk = $('#desk'), win = $('.win'), hand = $('.hand'), get = $('.get'), bar = $('#bar'), arcP = new Pane('#arches');
const prog = el => { const r = el.getBoundingClientRect(); return {p: -r.top / Math.max(1, r.height - innerHeight), on: r.top < innerHeight && r.bottom > 0, r}; };
let lastY = scrollY, sm = {};
const ease = (k, v) => sm[k] === undefined || still || Math.abs(sm[k] - v) > .25 ? sm[k] = v : sm[k] += (v - sm[k]) * .22;
function frame(now) {
  const t = still ? 1.7 : now / 1000; mouse.x += (mouse.tx - mouse.x) * .06; mouse.y += (mouse.ty - mouse.y) * .06;
  const a = prog(open), b = prog(story), c = prog(chain), d = desk.getBoundingClientRect(), e = get.getBoundingClientRect(); let teal = false;
  if (a.on) teal = opening(cl(ease('a', a.p)), t); else if (!hVid.paused) hVid.pause();
  scenes(cl(ease('b', b.p), -.2, 1), t, b.r.top < innerHeight && b.r.bottom > 0); if (b.r.top < innerHeight * 3) fetchClip(0);
  if (c.on) stack(cl(ease('c', c.p)), t);
  if (d.top < innerHeight && d.bottom > 0) { const q = still ? 1 : eo(pr(innerHeight - d.top, 0, innerHeight * .75)); win.style.transform = `rotateX(${(1 - q) * 38}deg) scale(${lerp(.86, 1, q)})`; hand.style.transform = `translateY(${still ? 0 : cl((d.top + d.height * .3) / innerHeight, -.5, 1) * 90}px)`; }
  if (e.top < innerHeight && e.bottom > 0) { const {w, h} = arcP.begin(); arches(t * .7, w / 2, 230, '#ffffff', .2, 12, Math.max(70, w * .07), h); if (e.top < innerHeight * .75) get.classList.add('seen'); if (e.top < 60) teal = true; }
  bar.classList.toggle('teal', teal);
  const y = scrollY; if (Math.abs(y - lastY) > 6) { bar.classList.toggle('away', y > lastY && y > innerHeight * .5 && !teal && !b.on && !a.on && !c.on); lastY = y; }
  if (!still) requestAnimationFrame(frame);
}
if (still) { addEventListener('scroll', () => requestAnimationFrame(frame), {passive: true}); addEventListener('resize', () => requestAnimationFrame(frame)); document.fonts.ready.then(() => requestAnimationFrame(frame)); }
requestAnimationFrame(frame);
}
