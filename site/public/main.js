// Everything that moves is in the first section: scenes that change by themselves, with clips of the real app on
// a phone. Below it, the page is plain HTML. Nothing runs while the section is out of sight.
{
const $ = (s, el = document) => el.querySelector(s), $$ = (s, el = document) => [...el.querySelectorAll(s)];
const still = matchMedia('(prefers-reduced-motion:reduce)').matches;

// the visitor's own system stands out
const ua = navigator.userAgent, os = /android/i.test(ua) ? 'android' : /iphone|ipad/i.test(ua) || /mac/i.test(ua) && navigator.maxTouchPoints > 1 ? '' : /win/i.test(ua) ? 'windows' : /mac/i.test(ua) ? 'mac' : /linux/i.test(ua) ? 'linux' : '';
if (os) $(`[data-os=${os}]`).classList.add('mine');

/* ---------- the scenes ---------- */
const C = {bg:'#0B1016',deep:'#0B3440',ink:'#EEF3F7',cy:'#67E8F9',good:'#34D399',warn:'#FBBF24',bad:'#F87171',vio:'#A79BFA'};
const DE = '<svg viewBox="0 0 30 21"><path d="M0 0h30v7H0z" fill="#111"/><path d="M0 7h30v7H0z" fill="#D00"/><path d="M0 14h30v7H0z" fill="#FFCE00"/></svg>';
// sec: how long it stays. tag: what comes up at second `from`, x and y in parts of the phone from its centre. draw: what is drawn behind the phone
const SCENES = [
  {pic: 'media/android-home.webp', sec: 6, draw: orbit},
  {clip: 'connect', sec: 6.2, draw: rings, tag: {cls: 'ip', html: `${DE}<span>198.51.100.24</span>`, x: -.12, y: -.12, from: 3.2}},
  {clip: 'graph', sec: 5.4},
  {clip: 'live', sec: 5, tag: {cls: 'stamp', html: 'Blocked', x: 0, y: -.22, from: 2.8}},
  {clip: 'dns', sec: 6.4, draw: ads},
  {clip: 'proxy', sec: 6, draw: share},
];
const show = $('.show'), stage = $('.stage'), phone = $('.phone'), glass = $('.glass'), words = $$('.words>div'), steps = $('.steps'), hold = $('#hold');
const TILT = 'perspective(1400px) rotateY(-16deg) rotate(1deg)', SIDE = a => `perspective(1400px) rotateY(${a}deg) rotate(1deg)`;
const svg = n => `<svg viewBox="0 0 24 24"><path d="${ICONS[n]}"/></svg>`;
SCENES.forEach((s, i) => {
  // under each clip lies its first frame, so that the screen is never empty while a clip loads or starts
  s.img = new Image(); s.img.alt = ''; s.img.src = s.pic || `media/${s.clip}.webp`; glass.append(s.img);
  if (s.clip) { s.vid = document.createElement('video'); Object.assign(s.vid, {muted: true, playsInline: true, preload: 'auto'}); glass.append(s.vid); }
  if (s.tag) { s.el = document.createElement('div'); s.el.className = 'tag ' + s.tag.cls; s.el.innerHTML = s.tag.html; stage.append(s.el); }
  s.dot = document.createElement('button'); s.dot.type = 'button'; s.dot.className = 'dot'; s.dot.setAttribute('aria-label', `Scene ${i + 1}: ${words[i].firstElementChild.innerText.replace(/\s+/g, ' ')}`); s.dot.onclick = () => go(i); steps.append(s.dot);
});
// a clip is fetched whole, so that it starts again at once, also from a server that can't send a part of a file
const load = s => s.vid && (s.got ??= fetch(`media/${s.clip}.mp4`).then(r => r.ok ? r.blob() : Promise.reject()).then(b => { s.vid.src = URL.createObjectURL(b); }).catch(() => { s.got = null; }));
let cur = -1, u = 0, turning = false, paused = still, seen = true;

function screen(i) { SCENES.forEach((s, j) => { s.img.classList.toggle('on', j === i); s.vid?.classList.remove('on'); }); }
async function clip(s) {
  const v = s.vid; if (!v) return; await load(s); if (SCENES[cur] !== s) return;
  const start = () => { if (SCENES[cur] !== s) return; const f = () => SCENES[cur] === s && v.classList.add('on'); v.requestVideoFrameCallback ? v.requestVideoFrameCallback(f) : v.addEventListener('timeupdate', f, {once: true}); if (paused) return; v.play().catch(() => {}); };
  if (v.currentTime > 0) { v.addEventListener('seeked', start, {once: true}); v.currentTime = 0; } else start();
}
function go(i) {
  if (turning || i === cur) return; const first = cur < 0, old = SCENES[cur], s = SCENES[i];
  words.forEach((w, j) => { if (j === i) { w.classList.add('next'); void w.offsetWidth; w.classList.remove('next'); } w.classList.toggle('on', j === i); });
  SCENES.forEach((x, j) => { x.el?.classList.remove('on'); j === i ? x.dot.setAttribute('aria-current', 'true') : x.dot.removeAttribute('aria-current'); });
  const land = () => { old?.vid?.pause(); cur = i; u = 0; screen(i); apps.forEach(a => a.el.hidden = i !== 0); if (still) { u = 99; paint(0); if (s.vid) { load(s); s.vid.onloadedmetadata = () => { s.vid.currentTime = s.vid.duration - .1; }; s.vid.onseeked = () => cur === i && s.vid.classList.add('on'); if (s.vid.readyState) s.vid.onloadedmetadata(); } } else clip(s); load(SCENES[(i + 1) % SCENES.length]); };
  if (first || still) return land();
  // the phone turns away, and comes back with the next screen. It never turns so far that it is gone, or that looks like a blink
  turning = true; show.classList.add('turn');
  phone.animate([{transform: TILT}, {transform: SIDE(-83)}], {duration: 280, easing: 'cubic-bezier(.5,0,.9,.5)', fill: 'forwards'}).finished.then(a => {
    land(); turning = false; show.classList.remove('turn'); phone.animate([{transform: SIDE(83)}, {transform: TILT}], {duration: 750, easing: 'cubic-bezier(.16,1,.3,1)'}); a.cancel();
  });
}
function halt(p) { paused = p; hold.classList.toggle('off', p); hold.setAttribute('aria-label', p ? 'Play the animation' : 'Pause the animation'); const v = SCENES[cur]?.vid; if (v) p || !seen ? v.pause() : v.currentTime < v.duration - .05 && v.play().catch(() => {}); if (!p) wake(); }
hold.onclick = () => halt(!paused); if (still) hold.hidden = true;

/* ---------- drawing behind the phone ---------- */
const cv = $('#fx'), g = cv.getContext('2d'); let W, H, X, Y, PW, L, small;
const cl = (x, a = 0, b = 1) => x < a ? a : x > b ? b : x, lerp = (a, b, p) => a + (b - a) * p, pr = (t, a, d) => cl((t - a) / d), eo = x => 1 - (1 - x) ** 4, back = x => 1 + 2.55 * (x - 1) ** 3 + 1.55 * (x - 1) ** 2;
const rnd = n => { const s = Math.sin(n * 127.1 + 311.7) * 43758.5453; return s - Math.floor(s); };
const P2 = {}; for (const k in ICONS) P2[k] = new Path2D(ICONS[k]);
function measure() {
  const d = Math.min(devicePixelRatio || 1, 1.5), r = show.getBoundingClientRect(), q = stage.getBoundingClientRect(); W = r.width; H = r.height; cv.width = Math.round(W * d); cv.height = Math.round(H * d); g.setTransform(d, 0, 0, d, 0, 0);
  small = innerWidth <= 760; PW = phone.offsetWidth; L = q.left - r.left; X = q.left - r.left + phone.offsetLeft + PW / 2; Y = q.top - r.top + phone.offsetTop + phone.offsetHeight / 2;
  SCENES.forEach(s => { if (s.el) { s.el.style.left = phone.offsetLeft + PW * (.5 + s.tag.x) + 'px'; s.el.style.top = phone.offsetTop + PW * 1.045 * (1 + s.tag.y) + 'px'; } });
  if (cur >= 0) paint(0);
}
const box = (x, y, w, h, r, fill, line, lw = 3) => { g.beginPath(); g.roundRect(x, y, w, h, r); if (fill) { g.fillStyle = fill; g.fill(); } if (line) { g.strokeStyle = line; g.lineWidth = lw; g.stroke(); } };
const dot = (x, y, c, r, a = 1) => { g.fillStyle = c; g.globalAlpha = a * .22; g.beginPath(); g.arc(x, y, r * 2.4, 0, 7); g.fill(); g.globalAlpha = a; g.beginPath(); g.arc(x, y, r, 0, 7); g.fill(); g.globalAlpha = 1; };
const ring = (x, y, r, c, a, lw) => { g.globalAlpha = a; g.strokeStyle = c; g.lineWidth = lw; g.beginPath(); g.arc(x, y, r, 0, 7); g.stroke(); g.globalAlpha = 1; };
const text = (s, x, y, z) => { g.font = `800 ${z}px "Red Hat Display",system-ui,sans-serif`; g.textAlign = 'center'; g.textBaseline = 'middle'; g.fillStyle = C.ink; g.fillText(s, x, y); };

const apps = [['#F59E0B', 'compass'], ['#E5484D', 'play'], ['#2AABEE', 'message-circle'], ['#8E4EC6', 'mail'], ['#2E8B57', 'landmark'], ['#EA6A12', 'gamepad-2']].map(([c, n]) => { const el = document.createElement('div'); el.className = 'app'; el.style.background = c; el.innerHTML = svg(n); stage.append(el); return {el, c}; });
function orbit(t) {
  const rx = small ? Math.min(W * .4, PW * .86) : Math.min((W - L) / 2 - PW * .14, PW * 1.02), ry = PW * (small ? .62 : .86), oy = small ? 0 : 0, cy = small ? Y - PW * .245 : Y;
  apps.forEach(({el, c}, i) => {
    const a = i / 6 * 6.283 + t * .28 + .4, z = Math.sin(a), k = 1 + z * .14, e = still ? 1 : back(pr(t, .15 + i * .07, .5)), x = Math.cos(a) * rx * lerp(.2, 1, e), y = z * ry * lerp(.2, 1, e) + oy;
    el.style.setProperty('--s', PW * (small ? .28 : .25) + 'px'); el.style.zIndex = z > 0 ? 2 : -1; el.style.transform = `translate(${x.toFixed(1)}px,${y.toFixed(1)}px) scale(${(k * e).toFixed(3)})`;
    for (let j = 0; j < 4; j++) { const p = (t * .3 + j / 4 + rnd(i * 9 + j) * .2) % 1, b = rnd(i * 31 + j * 7) * 6.283, d = PW * (.2 + p * .95); dot(X + x + Math.cos(b) * d, cy + y + Math.sin(b) * d, [C.cy, C.vio, C.warn, C.bad][(i + j) % 4], 2.6, (1 - p) * cl(p * 6) * e); }
  });
}
function rings(t) { for (let j = 0; j < 3; j++) { const p = pr(t, 2.6 + j * .18, 1.2); if (p > 0 && p < 1) ring(X, Y - PW * .3, PW * (.45 + 1.4 * eo(p)), C.good, .6 * (1 - p), 5 * (1 - p) + 1); } }
const ADS = [['50% OFF', '#B45309'], ['You won!', '#C02667'], ['Tracker', '#8E4EC6'], ['AD', '#C2500A'], ['Click here', '#C02667']];
function ads(t) {
  const up = eo(pr(t, .7, .5)), pad = small ? 11 : 20, rx = PW / 2 + pad, ry = PW * 1.045 + pad, z = small ? 16 : 24; if (!up) return;
  g.globalAlpha = up; box(X - rx, Y - ry, 2 * rx, 2 * ry, PW * .137 + pad, null, C.cy); g.globalAlpha = 1;
  for (let i = 0; i < 9; i++) {
    const hit = 1.5 + i * .5, side = i % 2 ? 1 : -1, [s, c] = ADS[i % 5], p = pr(t, hit - .8, .8), b = pr(t, hit, .7); if (p <= 0 || b >= 1) continue;
    const wall = X + side * rx, w = s.length * z * .56 + z * 1.3, x = wall + side * w / 2, y = Y + ry * lerp(small ? -.8 : -.7, small ? .1 : .6, rnd(i * 5 + 2)), q = p * p;
    if (!b) { g.save(); g.globalAlpha = cl(p * 5); g.translate(x + side * (small ? 120 : Math.min(300, X - rx - w - L)) * (1 - q), y - 50 * side * (1 - q)); g.rotate(side * (1 - q) * .35); box(-w / 2, -z * 1.05, w, z * 2.1, z * .5, c); text(s, 0, 1, z); g.restore(); }
    else { ring(wall, y, z * (1 + 2.6 * eo(b)), C.cy, 1 - b, 4 * (1 - b) + .5); g.fillStyle = c; for (let k = 0; k < 7; k++) { const a = k / 7 * 6.28 + i, d = eo(b) * z * (2 + rnd(k + i) * 2.4); g.globalAlpha = 1 - b; g.fillRect(x + Math.cos(a) * d - 5, y + Math.sin(a) * d + b * b * 80 - 4, 10, 8); } g.globalAlpha = 1; }
  }
}
function share(t) {
  const s = small ? 62 : PW * .3, o = small ? Math.min(W / 2 - 46, PW * .95) : Math.min(PW * .95, (W - L) / 2 - s * .55);
  [['tv', 'TV', -1, -.62], ['laptop', 'Laptop', 1, -.62], ['gamepad-2', 'Console', -1, small ? -.02 : .5], ['tablet', 'Tablet', 1, small ? -.02 : .5]].forEach(([n, l, a, b], i) => {
    const e = still ? 1 : back(pr(t, .4 + i * .2, .5)), x = X + a * o, y = Y + PW * 1.045 * b, k = cl(e); if (e <= 0) return;
    g.strokeStyle = C.good; g.lineWidth = 2.5; g.beginPath(); g.moveTo(x, y); g.lineTo(lerp(x, X, k), lerp(y, Y, k)); g.stroke();
    for (let j = 0; j < 3; j++) { const p = (t * .55 + j / 3 + i * .2) % 1; dot(lerp(x, X, p), lerp(y, Y, p), C.good, 3.5, k); }
    g.save(); g.translate(x, y); g.scale(e, e); box(-s / 2, -s / 2, s, s, s * .24, C.deep, C.good, 2.5); text(l, 0, s * .29, Math.max(12, s * .17)); g.translate(-s * .22, -s * .36); g.scale(s * .44 / 24, s * .44 / 24); g.strokeStyle = C.ink; g.lineWidth = 1.9; g.lineCap = g.lineJoin = 'round'; g.stroke(P2[n]); g.restore();
  });
}
function paint(dt) { const s = SCENES[cur]; u += dt; g.clearRect(0, 0, W, H); if (s.draw) s.draw(still ? 2.2 : u); s.el?.classList.toggle('on', !turning && u > s.tag.from); }

/* ---------- time ---------- */
let last = 0, run = false;
function tick(now) {
  if (paused || !seen || document.hidden) { run = false; return; }
  const dt = Math.min((now - last) / 1000, .05); last = now; paint(dt);
  if (!turning && u > SCENES[cur].sec) go((cur + 1) % SCENES.length);
  requestAnimationFrame(tick);
}
function wake() { if (run || paused || !seen || document.hidden) return; run = true; last = performance.now(); requestAnimationFrame(tick); }
measure(); go(0); wake();
new ResizeObserver(measure).observe(show); document.fonts.ready.then(measure);
new IntersectionObserver(e => { seen = e[e.length - 1].isIntersecting; const v = SCENES[cur]?.vid; if (!seen) v?.pause(); else if (!paused) { if (v && v.currentTime < (v.duration || 0) - .05) v.play().catch(() => {}); wake(); } }, {threshold: .05}).observe(show);
document.addEventListener('visibilitychange', wake);
}
