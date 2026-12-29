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
// name: the tab. sec: how long it stays. draw: what is drawn behind the phone. tags: what comes up around it, each
// [text, x, y, second, kind]: x in widths of the phone from its middle, y in halves of its height, at which second it comes, and its look
const ms = (n, v, y, s, c = '') => [`${n}<b>${v}</b>`, .5, y, s, 'ms ' + c];
// the version in this file's address, from stamp.py, goes on the clips too
const VER = new URL(document.currentScript.src).search;
const SCENES = [
  {name: 'Tunely', pic: 'media/home.webp', sec: 2.2, draw: orbit},
  {name: 'VPN', clip: 'connect', sec: 2.7, draw: rings, tags: [[`${DE}<span>198.51.100.24</span>`, -.12, -.12, 2, 'ip']]},
  {name: 'Graph', clip: 'graph', sec: 2.4, tags: [['Live speed', .5, -.7, .4], ['Where it comes out', -.45, -.2, .6], ['What is blocked', .5, .5, .8, 'red']]},
  {name: 'Requests', clip: 'live', sec: 2.6, tags: [['Blocked', 0, -.22, 1.65, 'stamp']]},
  {name: 'Speed test', clip: 'tests', sec: 2.4, tags: [ms('Office server', '38 ms', -.66, .6), ms('Frankfurt', '64 ms', -.4, .72), ms('Amsterdam', '71 ms', -.14, .84), ms('Tokyo', '684 ms', .12, .96, 'slow')]},
  {name: 'Profiles', clip: 'profiles', sec: 2.5, tags: [['In Iran', -.45, -.5, .2, '', 1], ['Abroad', -.45, -.5, 1.1, 'vio']]},
  {name: 'Ad blocker', clip: 'dns', sec: 2.7, draw: ads},
  {name: 'Rules', clip: 'rules', sec: 2.5, tags: [['This app', .5, -.7, .5], ['By this server', -.45, -.32, 1], ['Only on Wi-Fi', .5, -.02, 1.35]]},
  {name: 'Sharing', clip: 'proxy', sec: 2.4, draw: share},
  {name: 'Reports', clip: 'reports', sec: 2.4, tags: [['Every app, every day', .45, -.12, .9]]},
  {name: 'Simple', clip: 'simple', sec: 2.4, tags: [['One button', .48, -.45, .3]]},
  {name: 'Computer', pic: 'media/home.webp', sec: 2.6, pc: true},
];
const show = $('.show'), stage = $('.stage'), phone = $('.phone'), glass = $('.glass'), words = $$('.words>div'), steps = $('.tabs'), hold = $('#hold');
// the phone in 3D. yaw is where it faces; turn is how it gets to the next scene, and drag is what a finger adds
const cv3 = document.createElement('canvas'); cv3.className = 'phone3d'; let body = null; try { body = typeof makePhone === 'function' && makePhone(cv3); } catch {}
if (body) { stage.append(cv3); stage.classList.add('gl'); cv3.addEventListener('webglcontextlost', () => { body = null; stage.classList.remove('gl'); cv3.remove(); }); }
const YAW = -.42, SPIN = .68; let turn = null, drag = 0, held = false, shown = '';
const TILT = 'perspective(1400px) rotateY(-16deg) rotate(1deg)', SIDE = a => `perspective(1400px) rotateY(${a}deg) rotate(1deg)`;
const svg = n => `<svg viewBox="0 0 24 24"><path d="${ICONS[n]}"/></svg>`;
SCENES.forEach((s, i) => {
  // under each clip lies its first frame, so that the screen is never empty while a clip loads or starts
  s.img = new Image(); s.img.alt = ''; s.img.src = (s.pic || `media/${s.clip}.webp`) + VER; glass.append(s.img);
  if (s.clip) { s.vid = document.createElement('video'); Object.assign(s.vid, {muted: true, playsInline: true, preload: 'auto'}); glass.append(s.vid); }
  s.els = (s.tags || []).map(t => { const e = document.createElement('div'); e.className = 'tag ' + (t[4] || ''); e.innerHTML = t[0]; stage.append(e); return e; });
  s.dot = document.createElement('button'); s.dot.type = 'button'; s.dot.innerHTML = `<span></span>${s.name}`; s.fill = s.dot.firstChild; s.dot.onclick = () => { more = 5; go(i); }; steps.append(s.dot);
});
// a clip is fetched whole, so that it starts again at once, also from a server that can't send a part of a file
const load = s => s.vid && (s.got ??= fetch(`media/${s.clip}.mp4${VER}`).then(r => r.ok ? r.blob() : Promise.reject()).then(b => { s.vid.src = URL.createObjectURL(b); }).catch(() => { s.got = null; }));
let cur = -1, u = 0, more = 0, turning = false, paused = still, seen = true;

function screen(i) { SCENES.forEach((s, j) => { s.img.classList.toggle('on', j === i); s.vid?.classList.remove('on'); }); }
async function clip(s) {
  const v = s.vid; if (!v) return; await load(s); if (SCENES[cur] !== s) return;
  const start = () => { if (SCENES[cur] !== s) return; const f = () => { if (SCENES[cur] === s) { v.classList.add('on'); s.live = true; } }; v.requestVideoFrameCallback ? v.requestVideoFrameCallback(f) : v.addEventListener('timeupdate', f, {once: true}); if (paused) return; v.play().catch(() => {}); };
  if (v.currentTime > 0) { v.addEventListener('seeked', start, {once: true}); v.currentTime = 0; } else start();
}
function go(i, way = 1) {
  if (turning || i === cur) return; const first = cur < 0, old = SCENES[cur], s = SCENES[i];
  words.forEach((w, j) => { if (j === i) { w.classList.add('next'); void w.offsetWidth; w.classList.remove('next'); } w.classList.toggle('on', j === i); });
  SCENES.forEach((x, j) => { x.els.forEach(e => e.classList.remove('on')); x.fill.style.transform = 'scaleX(0)'; j === i ? x.dot.setAttribute('aria-current', 'true') : x.dot.removeAttribute('aria-current'); });
  s.fill.style.transform = 'scaleX(0)';
  steps.scrollTo({left: s.dot.offsetLeft - (steps.clientWidth - s.dot.offsetWidth) / 2, behavior: still || first ? 'auto' : 'smooth'});
  const land = () => { old?.vid?.pause(); cur = i; u = paused ? 99 : 0; s.live = false; screen(i); stage.classList.toggle('pc', !!s.pc); apps.forEach(a => a.el.hidden = i !== 0); if (still) { u = 99; paint(0); if (s.vid) { load(s); s.vid.onloadedmetadata = () => { s.vid.currentTime = s.vid.duration - .1; }; s.vid.onseeked = () => { if (cur === i) { s.vid.classList.add('on'); s.live = true; paint(0); } }; if (s.vid.readyState) s.vid.onloadedmetadata(); } } else clip(s); for (const k of [1, 2, 3]) load(SCENES[(i + k) % SCENES.length]); };
  if (first || still) return land();
  // the phone turns away, and comes back with the next screen. It never turns so far that it is gone, or that looks like a blink
  turning = true; show.classList.add('turn');
  if (body) { turn = {t: 0, way, land}; wake(); return; }
  phone.animate([{transform: TILT}, {transform: SIDE(-83)}], {duration: 170, easing: 'cubic-bezier(.5,0,.9,.5)', fill: 'forwards'}).finished.then(a => {
    land(); turning = false; show.classList.remove('turn'); phone.animate([{transform: SIDE(83)}, {transform: TILT}], {duration: 480, easing: 'cubic-bezier(.16,1,.3,1)'}); a.cancel();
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
  SCENES.forEach(s => s.els.forEach((e, j) => { e.style.left = phone.offsetLeft + PW * (.5 + s.tags[j][1]) + 'px'; e.style.top = phone.offsetTop + PW * 1.045 * (1 + s.tags[j][2]) + 'px'; }));
  $('.pc-win').style.top = phone.offsetTop + PW * (small ? .95 : 1.045) + 'px';
  if (body) { body.size(PW); cv3.style.left = phone.offsetLeft + PW / 2 + 'px'; cv3.style.top = phone.offsetTop + phone.offsetHeight / 2 + 'px'; }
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
    const a = i / 6 * 6.283 + t * .45 + .4, z = Math.sin(a), k = 1 + z * .14, e = still ? 1 : back(pr(t, i * .04, .35)), x = Math.cos(a) * rx * lerp(.2, 1, e), y = z * ry * lerp(.2, 1, e) + oy;
    el.style.setProperty('--s', PW * (small ? .28 : .25) + 'px'); el.style.zIndex = z > 0 ? 2 : -1; el.style.transform = `translate(${x.toFixed(1)}px,${y.toFixed(1)}px) scale(${(k * e).toFixed(3)})`;
    for (let j = 0; j < 4; j++) { const p = (t * .3 + j / 4 + rnd(i * 9 + j) * .2) % 1, b = rnd(i * 31 + j * 7) * 6.283, d = PW * (.2 + p * .95); dot(X + x + Math.cos(b) * d, cy + y + Math.sin(b) * d, [C.cy, C.vio, C.warn, C.bad][(i + j) % 4], 2.6, (1 - p) * cl(p * 6) * e); }
  });
}
function rings(t) { for (let j = 0; j < 3; j++) { const p = pr(t, 1.5 + j * .13, .9); if (p > 0 && p < 1) ring(X, Y - PW * .3, PW * (.45 + 1.4 * eo(p)), C.good, .6 * (1 - p), 5 * (1 - p) + 1); } }
const ADS = [['50% OFF', '#B45309'], ['You won!', '#C02667'], ['Tracker', '#8E4EC6'], ['AD', '#C2500A'], ['Click here', '#C02667']];
function ads(t) {
  const up = eo(pr(t, .3, .3)), pad = small ? 11 : 20, rx = PW / 2 + pad, ry = PW * 1.045 + pad, z = small ? 16 : 24; if (!up) return;
  g.globalAlpha = up; box(X - rx, Y - ry, 2 * rx, 2 * ry, PW * .137 + pad, null, C.cy); g.globalAlpha = 1;
  for (let i = 0; i < 8; i++) {
    const hit = .65 + i * .27, side = i % 2 ? 1 : -1, [s, c] = ADS[i % 5], p = pr(t, hit - .5, .5), b = pr(t, hit, .5); if (p <= 0 || b >= 1) continue;
    const wall = X + side * rx, w = s.length * z * .56 + z * 1.3, x = wall + side * w / 2, y = Y + ry * lerp(small ? -.8 : -.7, small ? .1 : .6, rnd(i * 5 + 2)), q = p * p;
    if (!b) { g.save(); g.globalAlpha = cl(p * 5); g.translate(x + side * (small ? 120 : Math.min(300, X - rx - w - L)) * (1 - q), y - 50 * side * (1 - q)); g.rotate(side * (1 - q) * .35); box(-w / 2, -z * 1.05, w, z * 2.1, z * .5, c); text(s, 0, 1, z); g.restore(); }
    else { ring(wall, y, z * (1 + 2.6 * eo(b)), C.cy, 1 - b, 4 * (1 - b) + .5); g.fillStyle = c; for (let k = 0; k < 7; k++) { const a = k / 7 * 6.28 + i, d = eo(b) * z * (2 + rnd(k + i) * 2.4); g.globalAlpha = 1 - b; g.fillRect(x + Math.cos(a) * d - 5, y + Math.sin(a) * d + b * b * 80 - 4, 10, 8); } g.globalAlpha = 1; }
  }
}
function share(t) {
  const s = small ? 62 : PW * .3, o = small ? Math.min(W / 2 - 46, PW * .95) : Math.min(PW * .95, (W - L) / 2 - s * .55);
  [['tv', 'TV', -1, -.62], ['laptop', 'Laptop', 1, -.62], ['gamepad-2', 'Console', -1, small ? -.02 : .5], ['tablet', 'Tablet', 1, small ? -.02 : .5]].forEach(([n, l, a, b], i) => {
    const e = still ? 1 : back(pr(t, .15 + i * .1, .35)), x = X + a * o, y = Y + PW * 1.045 * b, k = cl(e); if (e <= 0) return;
    g.strokeStyle = C.good; g.lineWidth = 2.5; g.beginPath(); g.moveTo(x, y); g.lineTo(lerp(x, X, k), lerp(y, Y, k)); g.stroke();
    for (let j = 0; j < 3; j++) { const p = (t * .55 + j / 3 + i * .2) % 1; dot(lerp(x, X, p), lerp(y, Y, p), C.good, 3.5, k); }
    g.save(); g.translate(x, y); g.scale(e, e); box(-s / 2, -s / 2, s, s, s * .24, C.deep, C.good, 2.5); text(l, 0, s * .29, Math.max(12, s * .17)); g.translate(-s * .22, -s * .36); g.scale(s * .44 / 24, s * .44 / 24); g.strokeStyle = C.ink; g.lineWidth = 1.9; g.lineCap = g.lineJoin = 'round'; g.stroke(P2[n]); g.restore();
  });
}
function pose(dt) {
  if (!body) return; const s = SCENES[cur]; let a = 0;
  if (turn) { turn.t += dt; const p = cl(turn.t / SPIN), e = p < .5 ? 2 * p * p : 1 - (2 - 2 * p) ** 2 / 2; a = turn.from ?? (turn.from = drag, drag); a = lerp(a, turn.way * Math.PI * -2, e); if (turn.land && p >= .5) { turn.land(); turn.land = null; turning = false; show.classList.remove('turn'); } if (p >= 1) { turn = null; a = 0; } drag = 0; }
  else { if (!held) drag *= Math.exp(-dt * 12); a = drag; }
  const now = SCENES[cur], src = now.live ? now.vid : now.img, id = cur + (now.live ? '@' + now.vid.currentTime : ''), ok = now.live ? now.vid.readyState > 1 : now.img.complete && now.img.naturalWidth;
  if (ok && id !== shown && body.app(src)) shown = id;
  const t = still ? 0 : performance.now() / 1000; body.draw(YAW + a + Math.sin(t * 1.1) * .07, .06 + Math.sin(t * .8) * .025, -.03);
}
function paint(dt) { pose(dt); const s = SCENES[cur]; if (!paused) u += dt; g.clearRect(0, 0, W, H); if (s.draw) s.draw(still ? 1.5 : u); s.els.forEach((e, j) => { const [, , , a, , b] = s.tags[j]; e.classList.toggle('on', !turning && u > a && !(b && u > b)); }); if (!turning) s.fill.style.transform = `scaleX(${still ? 1 : cl(u / (s.sec + more))})`; }

/* ---------- time ---------- */
let last = 0, run = false;
function tick(now) {
  if (paused && !turn && !held && Math.abs(drag) < .002 || !seen || document.hidden) { run = false; return; }
  const dt = Math.min((now - last) / 1000, .05); last = now; paint(dt);
  if (!turning && !held && !paused && u > SCENES[cur].sec + more) { more = 0; go((cur + 1) % SCENES.length); }
  requestAnimationFrame(tick);
}
function wake() { if (run || paused && !turn && !held || !seen || document.hidden) return; run = true; last = performance.now(); requestAnimationFrame(tick); }
// a finger, or the mouse, turns the phone; far enough to a side, it goes on to the next or the previous scene
{
  let x0 = 0, y0 = 0, id = null; const n = SCENES.length;
  const end = e => { if (e.pointerId !== id) return; id = null; const d = e.clientX - x0, far = e.type === 'pointerup' && Math.abs(d) > 36; held = false; show.classList.remove('held'); if (far && !turning) { more = 1; go((cur + (d < 0 ? 1 : n - 1)) % n, d < 0 ? 1 : -1); } };
  show.addEventListener('pointerdown', e => { if (id !== null || e.button || e.target.closest('a,button')) return; id = e.pointerId; x0 = e.clientX; y0 = e.clientY; });
  show.addEventListener('pointermove', e => { if (e.pointerId !== id) return; const d = e.clientX - x0; if (!held) { if (Math.abs(d) < 8 || Math.abs(d) < Math.abs(e.clientY - y0)) return; held = true; show.classList.add('held'); try { show.setPointerCapture(id); } catch {} wake(); } if (!turning && !still) drag = cl(d / 190, -1.1, 1.1); });
  show.addEventListener('pointerup', end); show.addEventListener('pointercancel', end);
}
measure(); go(0); wake();
new ResizeObserver(measure).observe(show); document.fonts.ready.then(measure);
new IntersectionObserver(e => { seen = e[e.length - 1].isIntersecting; const v = SCENES[cur]?.vid; if (!seen) v?.pause(); else if (!paused) { if (v && v.currentTime < (v.duration || 0) - .05) v.play().catch(() => {}); wake(); } }, {threshold: .05}).observe(show);
document.addEventListener('visibilitychange', wake);
}
