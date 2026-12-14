/* Film Kit v1 — Fitz applet runtime. Vanilla custom elements (f-*), reactive store, motion, charts, Fitz bridge.
   Loaded by the host before the applet fragment. No network, no dependencies. */
(() => {
'use strict';
if (window.Film) return;
const KIT_VERSION = 1;
const D = document, R = D.documentElement;
const BOOT = window.__FILM_BOOT || {};
const N = window.FitzNative || null;          // native bridge (absent in a desktop browser → dev mocks)
try { delete window.FitzNative; } catch (e) {}
try { delete window.__FILM_BOOT; } catch (e) {}

/* ================================================= utils ================================================= */
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const clamp = (v, a, b) => Math.min(b, Math.max(a, v));
const lerp = (a, b, t) => a + (b - a) * t;
const num = (v, d = 0) => { const n = typeof v === 'number' ? v : parseFloat(v); return isFinite(n) ? n : d; };
const isNum = v => v !== null && v !== '' && v !== undefined && isFinite(+v);
const unresolved = v => v != null && /\{[^{}]*\}/.test(v) && !/^\s*[\[{]\s*["'\[{]/.test(v);
const attr = (el, n, d = null) => { const v = el.getAttribute(n); return v == null || unresolved(v) ? d : v; };
const flag = (el, n) => el.hasAttribute(n) && !/^(false|0|no|null|undefined)$/i.test(el.getAttribute(n));
const list = v => v == null ? [] : Array.isArray(v) ? v : String(v).split(',').map(s => s.trim()).filter(Boolean);
const mk = (tag, cls, html) => { const e = D.createElement(tag); if (cls) e.className = cls; if (html != null) e.innerHTML = html; return e; };
const cssVar = (n, el = R) => getComputedStyle(el).getPropertyValue(n).trim();
const now = () => Date.now();
const clone = v => v === undefined ? undefined : JSON.parse(JSON.stringify(v));
const hash = s => { let h = 2166136261; for (const c of String(s)) { h ^= c.charCodeAt(0); h = Math.imul(h, 16777619); } return h >>> 0; };
const wait = ms => new Promise(r => setTimeout(r, ms));
const nextFrame = () => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)));
function parseOptions(v) {
  if (v == null) return [];
  if (Array.isArray(v)) return v.map(o => typeof o === 'object' ? { value: String(o.value ?? o.label), label: String(o.label ?? o.value), sub: o.sub, icon: o.icon } : { value: String(o), label: String(o) });
  const s = String(v).trim();
  if (s.startsWith('[')) { try { return parseOptions(JSON.parse(s)); } catch (e) {} }
  return list(s).map(p => { const i = p.indexOf(':'); return i > 0 ? { value: p.slice(0, i).trim(), label: p.slice(i + 1).trim() } : { value: p, label: p }; });
}
const toMs = x => {
  if (x == null || x === '') return NaN;
  if (typeof x === 'number') return x < 1e11 ? x * 1000 : x;
  if (/^\d+(\.\d+)?$/.test(x)) return toMs(+x);
  const t = Date.parse(x); return isNaN(t) ? NaN : t;
};
function ago(t) {
  const ms = toMs(t); if (isNaN(ms)) return t ? String(t) : '';
  const s = Math.max(0, (now() - ms) / 1000);
  if (s < 60) return 'now'; if (s < 3600) return Math.floor(s / 60) + 'm'; if (s < 86400) return Math.floor(s / 3600) + 'h';
  if (s < 86400 * 7) return Math.floor(s / 86400) + 'd';
  return new Date(ms).toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
}

/* ================================================= number formatting ================================================= */
const NF = new Map();
const nf = (o) => { const k = JSON.stringify(o); let f = NF.get(k); if (!f) { try { f = new Intl.NumberFormat(undefined, o); } catch (e) { f = new Intl.NumberFormat(undefined, {}); } NF.set(k, f); } return f; };
function fmt(v, format = 'number', o = {}) {
  if (!isNum(v)) return v == null || v === '' ? '—' : String(v);
  v = +v; const dec = o.decimals != null && o.decimals !== '' ? +o.decimals : null; const cur = (o.currency || 'USD').toUpperCase();
  const sign = o.signed && v > 0 ? '+' : '';
  let s;
  switch (format) {
    case 'currency': s = nf({ style: 'currency', currency: cur, minimumFractionDigits: dec ?? 2, maximumFractionDigits: dec ?? 2 }).format(v); break;
    case 'currency-compact': case 'money': s = Math.abs(v) >= 1e5 ? nf({ style: 'currency', currency: cur, notation: 'compact', maximumFractionDigits: 1 }).format(v) : nf({ style: 'currency', currency: cur, minimumFractionDigits: dec ?? 2, maximumFractionDigits: dec ?? 2 }).format(v); break;
    case 'percent': s = nf({ minimumFractionDigits: dec ?? 2, maximumFractionDigits: dec ?? 2 }).format(v) + '%'; break;
    case 'compact': s = nf({ notation: 'compact', maximumFractionDigits: dec ?? 1 }).format(v); break;
    case 'int': s = nf({ maximumFractionDigits: 0 }).format(v); break;
    case 'raw': s = String(v); break;
    default: s = nf({ minimumFractionDigits: dec ?? 0, maximumFractionDigits: dec ?? (Math.abs(v) < 10 ? 2 : Math.abs(v) < 1000 ? 2 : 0) }).format(v);
  }
  return (o.prefix || '') + sign + s + (o.suffix || '');
}
const toneOf = v => !isNum(v) ? '' : +v > 0 ? 'ok' : +v < 0 ? 'bad' : 'dim';

/* ================================================= springs (§6.1) ================================================= */
const SPRING_DEF = { jelly: [0.42, 380], bounce: [0.58, 520], snap: [0.82, 900] };
const SUPPORTS_LINEAR = (() => { try { return CSS.supports('animation-timing-function', 'linear(0, 0.5 50%, 1)'); } catch (e) { return false; } })();
const SPRINGS = {};
for (const [name, [z, k]] of Object.entries(SPRING_DEF)) {
  const w0 = Math.sqrt(k), zw = z * w0, wd = w0 * Math.sqrt(1 - z * z);
  const x = t => 1 - Math.exp(-zw * t) * (Math.cos(wd * t) + (zw / wd) * Math.sin(wd * t));
  const T = Math.log(1 / 0.002) / zw;
  const n = 56, pts = [];
  for (let i = 0; i <= n; i++) pts.push(i === n ? 1 : +x(T * i / n).toFixed(4));
  SPRINGS[name] = {
    ms: Math.round(T * 1000), fn: t => t >= 1 ? 1 : t <= 0 ? 0 : x(T * t),
    easing: SUPPORTS_LINEAR ? `linear(${pts.join(',')})` : (name === 'snap' ? 'cubic-bezier(.2,.9,.3,1)' : name === 'bounce' ? 'cubic-bezier(.34,1.45,.64,1)' : 'cubic-bezier(.3,1.8,.5,1)'),
  };
}
const sineInOut = t => -(Math.cos(Math.PI * t) - 1) / 2;
SPRINGS.drift = { ms: 2400, fn: sineInOut, easing: 'cubic-bezier(.37,0,.63,1)', drift: true };
SPRINGS.gentle = { ms: 420, fn: t => 1 - Math.pow(1 - t, 3), easing: 'cubic-bezier(.25,.1,.25,1)' };
SPRINGS.reduced = { ms: 150, fn: t => t, easing: 'ease-out' };
for (const k of ['jelly', 'bounce', 'snap']) { R.style.setProperty('--f-ease-' + k, SPRINGS[k].easing); R.style.setProperty('--f-ms-' + k, SPRINGS[k].ms + 'ms'); }

let reduced = !!BOOT.reduceMotion || (window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches);
let visible = BOOT.visible !== false;
R.classList.toggle('f-reduce', reduced);
/** The theme's motion personality: bounce (film), snap (ledger), gentle (paper), jelly (arcade). */
function personality() {
  if (reduced) return 'reduced';
  const m = cssVar('--f-motion') || 'bounce';
  return m === 'drift' ? 'gentle' : SPRINGS[m] ? m : 'bounce';
}
const springOf = p => SPRINGS[reduced ? 'reduced' : (p || personality())] || SPRINGS.bounce;
const themeStagger = () => reduced ? 0 : (parseFloat(cssVar('--f-stagger')) || 40);

/* ================================================= events ================================================= */
const bus = new Map();
const on = (t, fn) => { (bus.get(t) || bus.set(t, new Set()).get(t)).add(fn); return () => bus.get(t).delete(fn); };
const emit = (t, d) => { const s = bus.get(t); if (s) for (const fn of [...s]) { try { fn(d); } catch (e) { reportError(e); } } };

/* ================================================= native bridge ================================================= */
const pending = new Map(); let seq = 0;
function call(method, args) {
  return new Promise((res, rej) => {
    if (!N) { mock(method, args).then(res, rej); return; }
    const id = 'c' + (++seq); pending.set(id, { res, rej });
    try { N.call(id, method, JSON.stringify(args ?? null)); } catch (e) { pending.delete(id); rej(e); }
  });
}
function fire(method, args) { if (N) { try { N.call('', method, JSON.stringify(args ?? null)); } catch (e) {} } else mock(method, args).catch(() => {}); }

function reportError(e, where) {
  const msg = (e && (e.message || e.reason?.message)) || String(e);
  const stack = (e && e.stack) || '';
  try { console.warn('[film]', where || '', msg); } catch (x) {}
  fire('error', { message: String(msg).slice(0, 500), stack: String(stack).slice(0, 1500), where: where || '' });
}
window.addEventListener('error', e => { if (e.error || e.message) reportError(e.error || { message: e.message, stack: `${e.filename}:${e.lineno}:${e.colno}` }, 'uncaught'); });
window.addEventListener('unhandledrejection', e => reportError(e.reason || { message: 'Unhandled rejection' }, 'promise'));

/* ================================================= dev mocks (desktop browser only) ================================================= */
function rng(seed) { let s = seed || 1; return () => (s = (s * 16807) % 2147483647) / 2147483647; }
const MOCK_RANGES = { '1d': [78, 5 * 60e3], '5d': [65, 30 * 60e3], '1mo': [22, 864e5], '3mo': [63, 864e5], '6mo': [126, 864e5], 'ytd': [120, 864e5], '1y': [252, 864e5], '2y': [104, 6048e5], '5y': [260, 6048e5], 'max': [240, 2592e6] };
async function mock(method, a) {
  await wait(120 + Math.random() * 200);
  const r = rng(hash((a && (a.symbol || a.q)) || 'x'));
  switch (method) {
    case 'stocks.history': {
      const [n, step] = MOCK_RANGES[a.range] || MOCK_RANGES['1mo']; const rr = rng(hash(a.symbol + a.range));
      let p = 40 + (hash(a.symbol) % 600); const t0 = now() - n * step, candles = [];
      for (let i = 0; i < n; i++) { const o = p; p = Math.max(1, p * (1 + (rr() - 0.48) * 0.035)); const h = Math.max(o, p) * (1 + rr() * 0.012), l = Math.min(o, p) * (1 - rr() * 0.012); candles.push({ t: t0 + i * step, o, h, l, c: p, v: Math.round(rr() * 1e7) }); }
      return { symbol: a.symbol, currency: 'USD', range: a.range, interval: a.interval, candles };
    }
    case 'stocks.quote': return (a.symbols || []).map(s => { const rr = rng(hash(s)); const price = 40 + (hash(s) % 600) * (0.9 + rr() * 0.2); const chg = (rr() - 0.45) * price * 0.04; return { symbol: s, name: s + ' Inc.', price, change: chg, changePct: chg / price * 100, currency: 'USD', marketState: 'REGULAR', dayHigh: price * 1.01, dayLow: price * 0.99, volume: 1e7, marketCap: price * 1e9 }; });
    case 'stocks.search': return [{ symbol: String(a.q).toUpperCase(), name: a.q + ' Corp', exchange: 'NASDAQ', type: 'EQUITY' }];
    case 'news.search': case 'news.forSymbol': return Array.from({ length: a.limit || 5 }, (_, i) => ({ title: `${a.q || a.symbol}: headline number ${i + 1} about markets and things`, url: 'https://example.com/' + i, source: ['Reuters', 'Bloomberg', 'FT', 'WSJ'][i % 4], publishedAt: now() - (i + 1) * 3.6e6 * (1 + r() * 3) }));
    case 'search': return [{ title: 'Result for ' + a.q, url: 'https://example.com', snippet: 'Mock search result.' }];
    case 'fetch': { const res = await window.fetch(a.url, { method: a.method, headers: a.headers, body: a.body }); return { status: res.status, headers: {}, body: await res.text() }; }
    case 'ask': return { text: a.json ? '{"answer":"Mock answer (no native host)."}' : 'Mock answer — the native host is not attached, so this is a placeholder.' };
    case 'state.save': try { localStorage.setItem('film-dev-state', a.json); } catch (e) {} return true;
    case 'files.read': try { return localStorage.getItem('film-dev-file:' + a.path); } catch (e) { return null; }
    case 'files.write': try { localStorage.setItem('film-dev-file:' + a.path, a.data); } catch (e) {} return true;
    case 'files.list': return [];
    case 'refresh': return { routine: false };
    case 'agent': case 'runAction': return { started: window.confirm ? true : true };
    case 'log': console.log('[applet]', ...(a.args || [])); return true;
    default: return null;
  }
}

/* Fitz bow tie, "gathered fabric" (DESIGN §13). MIRRORS app/src/main/res/values/fitz_bow.xml, the single source of
   the bow geometry (108 × 108 viewport, knot at 54,54). FilmBowSyncTest fails if these strings drift from the XML. */
const BOW = {
  wingL: 'M50 49C41 41 31 35 24 35c-4 0-6 3-6 7v24c0 4 2 7 6 7 7 0 17-6 26-14z',
  wingR: 'M58 49C67 41 77 35 84 35c4 0 6 3 6 7v24c0 4-2 7-6 7-7 0-17-6-26-14z',
  shadeL: 'M50 49.5C46.5 47 43 46.4 40.6 47.4Q37.6 54 40.6 60.6C43 61.6 46.5 61 50 58.5z',
  shadeR: 'M58 49.5C61.5 47 65 46.4 67.4 47.4Q70.4 54 67.4 60.6C65 61.6 61.5 61 58 58.5z',
  creaseL: 'M47 51C39 46 31 42 24 41M47 57C39 62 31 66 24 67',
  creaseR: 'M61 51C69 46 77 42 84 41M61 57C69 62 77 66 84 67',
  knot: 'M51 43H57A6 6 0 0 1 63 49V59A6 6 0 0 1 57 65H51A6 6 0 0 1 45 59V49A6 6 0 0 1 51 43z',
  band: 'M48.5 48c2-1.6 9-1.6 11 0M48.5 60c2 1.6 9 1.6 11 0',
};
/* Bow-tie spinner (same motion as Compose FitzSpinner): wings flutter alternately about the knot with a springy ease,
   the knot pulses, and every other cycle the bow card-flips edge-on showing its darker side. Reduce motion → static
   bow with a gentle opacity pulse. Colours: --f-bow-* (theme tokens); .mono = currentColor (inside buttons). */
const BOW_VB = '14 26 80 56';
const bowSpinSvg = (cls = '') => `<svg class="f-bowspin ${cls}" viewBox="${BOW_VB}" aria-hidden="true"><g class="fp"><g class="wl"><path class="m" d="${BOW.wingL}"/><path class="c" d="${BOW.creaseL}"/></g><g class="wr"><path class="m" d="${BOW.wingR}"/><path class="c" d="${BOW.creaseR}"/></g><path class="k" d="${BOW.knot}"/></g></svg>`;
const BOW_SPIN_CSS = `
.f-bowspin{overflow:visible;display:inline-block;vertical-align:middle}
.f-bowspin *{transform-box:view-box;transform-origin:54px 54px}
.f-bowspin .m{fill:var(--f-bow-main,#FFC93C);animation:f-bow-side 2.8s linear infinite}
.f-bowspin .c{fill:none;stroke:var(--f-bow-crease,#A87C12);stroke-width:2.5;stroke-linecap:round}
.f-bowspin .k{fill:var(--f-bow-knot,#F5E6B8);animation:f-bow-pulse 1.4s ease-in-out infinite}
.f-bowspin .wl{animation:f-bow-flap-l 1.4s cubic-bezier(.34,1.45,.64,1) infinite}
.f-bowspin .wr{animation:f-bow-flap-r 1.4s cubic-bezier(.34,1.45,.64,1) .2s infinite}
.f-bowspin .fp{animation:f-bow-flip 2.8s ease-in-out infinite}
.f-bowspin.mono .m{fill:currentColor;opacity:.78;animation:none}.f-bowspin.mono .k{fill:currentColor}.f-bowspin.mono .c{display:none}
@keyframes f-bow-flap-l{0%,100%{transform:none}45%{transform:rotate(-9deg) scale(.94,.84)}}
@keyframes f-bow-flap-r{0%,100%{transform:none}45%{transform:rotate(9deg) scale(.94,.84)}}
@keyframes f-bow-pulse{0%,100%{transform:none}50%{transform:scale(1.08)}}
@keyframes f-bow-flip{0%,74%{transform:none}85%{transform:scaleX(.04)}96%,100%{transform:none}}
@keyframes f-bow-side{0%,80%{fill:var(--f-bow-main,#FFC93C)}81%,89%{fill:var(--f-bow-shade,#D4A933)}90%,100%{fill:var(--f-bow-main,#FFC93C)}}
@keyframes f-bow-breathe{0%,100%{opacity:1}50%{opacity:.55}}
html.f-reduce .f-bowspin *,:host-context(html.f-reduce) .f-bowspin *{animation:none!important}
html.f-reduce .f-bowspin,:host-context(html.f-reduce) .f-bowspin{animation:f-bow-breathe 1.6s ease-in-out infinite}
f-loader{display:inline-grid;place-items:center}f-loader .f-bowspin{width:var(--s,40px);height:calc(var(--s,40px) * .7)}
`;
(() => { const st = D.createElement('style'); st.textContent = `@layer film-kit {${BOW_SPIN_CSS}}`; (D.head || R).appendChild(st); })();
const BOW_ALL = `${BOW.wingL} ${BOW.wingR} ${BOW.knot}`;

/* ================================================= host chrome (closed shadow; applets cannot restyle) ================================================= */
const chrome = D.createElement('f-host-chrome');
const shadow = chrome.attachShadow({ mode: 'closed' });
shadow.innerHTML = `<style>
:host{all:initial}
*{box-sizing:border-box}
.bar{position:fixed;left:0;right:0;top:0;height:2px;background:linear-gradient(90deg,#FFC93C,#D4A933,#FFE08A,#FFC93C);background-size:200% 100%;opacity:0;transition:opacity .25s;animation:mv 1.2s linear infinite}
.bar.on{opacity:1}
@keyframes mv{to{background-position:-200% 0}}
.ld{position:fixed;inset:0;display:grid;place-items:center;opacity:0;transition:opacity .2s;background:var(--bg)}
.ld.on{opacity:1}
.ld svg{width:64px;height:45px}
${BOW_SPIN_CSS}
.ptr{position:fixed;left:50%;top:0;width:40px;height:40px;margin-left:-20px;border-radius:20px;background:var(--card);box-shadow:0 4px 16px rgba(0,0,0,.3);display:grid;place-items:center;transform:translateY(-48px);opacity:0}
.ptr svg{width:26px;height:26px;overflow:visible}
.ptr.spin svg{animation:rot .9s linear infinite}
@keyframes rot{to{transform:rotate(360deg)}}
.cf{position:fixed;inset:0;display:flex;align-items:flex-end;justify-content:center;padding:12px;pointer-events:auto;font:400 15px/22px Figtree,system-ui,sans-serif}
.cf .sc{position:absolute;inset:0;background:rgba(5,6,10,.5);animation:fi .2s both}
.cf .card{position:relative;width:100%;max-width:400px;background:var(--card);color:var(--tx);border-radius:32px 32px 20px 20px;padding:22px 20px 16px;border:1px solid var(--hl);box-shadow:0 16px 48px rgba(0,0,0,.45)}
.cf .card::before{content:"";position:absolute;inset:-1px;border-radius:inherit;padding:1.5px;background:linear-gradient(90deg,#FFC93C,#D4A933);-webkit-mask:linear-gradient(#000 0 0) content-box,linear-gradient(#000 0 0);-webkit-mask-composite:xor;mask-composite:exclude;pointer-events:none}
.cf .who{font:600 12px/16px Figtree,sans-serif;color:var(--dim);letter-spacing:.02em;display:flex;gap:6px;align-items:center}
.cf h2{margin:6px 0 0;font:600 22px/28px Fraunces,Georgia,serif;font-variation-settings:"SOFT" 100}
.cf p{margin:8px 0 0;color:var(--dim);overflow-wrap:anywhere;max-height:40vh;overflow:auto}
.cf q{display:block;margin-top:10px;padding:10px 12px;border-radius:14px;background:var(--q);color:var(--tx);font-size:14px;quotes:none;overflow-wrap:anywhere;max-height:30vh;overflow:auto}
.cf .act{display:flex;gap:8px;justify-content:flex-end;margin-top:18px}
.cf button{min-height:44px;padding:0 20px;border-radius:999px;border:0;font:600 15px Figtree,sans-serif;cursor:pointer}
.cf .no{background:transparent;color:var(--tx);box-shadow:inset 0 0 0 1px var(--hl)}
.cf .yes{background:var(--ac);color:var(--aci)}
.cf .yes.danger{background:#FF4D6A}
@keyframes fi{from{opacity:0}}
:host{--bg:#0E1530;--card:#1E2A4D;--tx:#F5F1E6;--dim:#BFC3D4;--hl:rgba(245,241,230,.12);--ac:#FFC93C;--aci:#16213E;--f-bow-main:#FFC93C;--f-bow-shade:#D4A933;--f-bow-crease:#A87C12;--f-bow-knot:#F5E6B8;--q:rgba(245,241,230,.06)}
:host([scheme=light]){--bg:#F7F1E3;--card:#FFFDF7;--tx:#16213E;--dim:#4A5370;--hl:rgba(22,33,62,.12);--ac:#16213E;--aci:#F7F1E3;--f-bow-main:#16213E;--f-bow-shade:#2C3A66;--f-bow-crease:#3D4D80;--f-bow-knot:#FFC93C;--q:rgba(22,33,62,.05)}
</style>
<div class="bar"></div>
<div class="ld">${bowSpinSvg()}</div>
<div class="ptr"><svg viewBox="${BOW_VB}" aria-hidden="true"><path d="${BOW_ALL}" pathLength="110" fill="none" stroke="var(--ac)" stroke-width="5" stroke-linejoin="round" stroke-dasharray="110" stroke-dashoffset="110"/></svg></div>`;
const $bar = shadow.querySelector('.bar'), $ld = shadow.querySelector('.ld'), $ptr = shadow.querySelector('.ptr'), $ptrPath = $ptr.querySelector('path');
function mountChrome() { if (chrome.parentNode !== R) R.appendChild(chrome); }
mountChrome();
new MutationObserver(() => { if (!chrome.isConnected) mountChrome(); }).observe(R, { childList: true });
const setScheme = s => chrome.setAttribute('scheme', s === 'light' ? 'light' : 'dark');
setScheme(BOOT.scheme || R.dataset.scheme);
let loaderTimer = setTimeout(() => $ld.classList.add('on'), 250);
function hideLoader() { clearTimeout(loaderTimer); $ld.classList.remove('on'); }

/** Kit-drawn confirmation requested by the native host (agent, runAction, new host, notify). Real taps only. */
function hostConfirm(token, o) {
  const wrap = mk('div', 'cf');
  wrap.innerHTML = `<div class="sc"></div><div class="card" role="dialog" aria-modal="true"><div class="who">${esc(o.who || '')}</div><h2>${esc(o.title || 'Allow?')}</h2>${o.body ? `<p>${esc(o.body)}</p>` : ''}${o.quote ? `<q>${esc(o.quote)}</q>` : ''}<div class="act"><button class="no">${esc(o.no || 'Not now')}</button><button class="yes${o.danger ? ' danger' : ''}">${esc(o.yes || 'Allow')}</button></div></div>`;
  shadow.appendChild(wrap);
  const card = wrap.querySelector('.card'), yes = wrap.querySelector('.yes'), no = wrap.querySelector('.no');
  card.animate([{ transform: 'translateY(40px) scale(.92)', opacity: 0 }, { transform: 'none', opacity: 1 }], { duration: reduced ? 150 : SPRINGS.bounce.ms, easing: reduced ? 'ease-out' : SPRINGS.bounce.easing, fill: 'both' });
  requestAnimationFrame(() => requestAnimationFrame(() => {
    const r = yes.getBoundingClientRect();
    try { N && N.confirmShown(token, JSON.stringify({ x: r.left, y: r.top, w: r.width, h: r.height })); } catch (e) {}
  }));
  const done = ok => (e) => {
    if (!e.isTrusted) return;
    wrap.remove();
    try { N && N.confirmResult(token, ok); } catch (x) {}
  };
  yes.addEventListener('click', done(true));
  no.addEventListener('click', done(false));
  wrap.querySelector('.sc').addEventListener('click', done(false));
}

/* pull to refresh (full screen only) */
let refreshing = 0;
function setRefreshing(d) { refreshing = Math.max(0, refreshing + d); $bar.classList.toggle('on', refreshing > 0); if (!refreshing) { $ptr.classList.remove('spin'); $ptr.style.transition = 'transform .25s, opacity .25s'; $ptr.style.transform = 'translateY(-48px)'; $ptr.style.opacity = 0; } }
if (BOOT.mode === 'full') {
  let y0 = null, pull = 0;
  window.addEventListener('touchstart', e => { y0 = (window.scrollY <= 0 && e.touches.length === 1 && !D.querySelector('.f-layer')) ? e.touches[0].clientY : null; pull = 0; }, { passive: true });
  window.addEventListener('touchmove', e => {
    if (y0 == null || refreshing) return;
    pull = Math.max(0, e.touches[0].clientY - y0);
    if (window.scrollY > 0) { y0 = null; pull = 0; }
    const p = clamp(pull / 90, 0, 1);
    $ptr.style.transition = 'none'; $ptr.style.opacity = p > 0.05 ? 1 : 0;
    $ptr.style.transform = `translateY(${-48 + Math.min(pull, 120) * 0.6}px) rotate(${p * 200}deg)`;
    $ptrPath.style.strokeDashoffset = 110 - 110 * p;
  }, { passive: true });
  window.addEventListener('touchend', () => {
    if (y0 == null) return; y0 = null;
    if (pull >= 90 && !refreshing) { $ptr.classList.add('spin'); haptic('confirm'); Fitz.refresh(); }
    else { $ptr.style.transition = 'transform .25s, opacity .25s'; $ptr.style.transform = 'translateY(-48px)'; $ptr.style.opacity = 0; }
  }, { passive: true });
}

/* ================================================= Fitz API (§7.6) ================================================= */
const fetchCache = new Map();
function wrapResponse(r) {
  const body = r && r.body != null ? String(r.body) : '';
  return { ok: r.status >= 200 && r.status < 300, status: r.status, headers: r.headers || {}, body, text: async () => body, json: async () => JSON.parse(body) };
}
let lastHaptic = 0;
function haptic(kind = 'tick') { const t = performance.now(); if (kind === 'tick' && t - lastHaptic < 35) return; lastHaptic = t; fire('ui.haptic', { kind }); }
const toMsCandles = h => { if (h && Array.isArray(h.candles)) h.candles = h.candles.map(c => ({ ...c, t: toMs(c.t) })); return h; };

const ST = { data: (() => { const s = BOOT.state; if (s && typeof s === 'object') return clone(s); if (!N) { try { return JSON.parse(localStorage.getItem('film-dev-state')) || {}; } catch (e) {} } return {}; })(), watch: new Map(), timer: 0, waiters: [] };
function stateChanged(k) { const s = ST.watch.get(k); if (s) for (const fn of [...s]) { try { fn(clone(ST.data[k]), k); } catch (e) { reportError(e, 'state.watch'); } } }
function stateSave() {
  return new Promise((res, rej) => {
    ST.waiters.push({ res, rej }); clearTimeout(ST.timer);
    ST.timer = setTimeout(() => {
      const w = ST.waiters.splice(0); const json = JSON.stringify(ST.data);
      if (json.length > 262144) { const e = new Error('Applet state is over 256 KB; not saved'); reportError(e, 'state'); w.forEach(x => x.rej(e)); return; }
      call('state.save', { json }).then(() => w.forEach(x => x.res(true)), e => w.forEach(x => x.rej(e)));
    }, 200);
  });
}

const refreshFns = [];
let booted = false, lastRefreshAt = 0;
async function runRefresh(fns = refreshFns, reason = 'open') {
  if (!fns.length) return;
  setRefreshing(+1);
  try { await Promise.all(fns.map(async fn => { try { await fn({ reason }); } catch (e) { reportError(e, 'onRefresh'); } })); }
  finally { lastRefreshAt = now(); setRefreshing(-1); emit('refreshed', { reason }); fire('refreshed', {}); }
}

let askCount = 0;
const Fitz = {
  kitVersion: KIT_VERSION,
  input: BOOT.input === undefined ? null : BOOT.input,
  params: BOOT.params || {},
  meta: Object.freeze({ ...(BOOT.meta || {}), kitVersion: KIT_VERSION, mode: BOOT.mode || 'card', get visible() { return visible; }, get lastRefresh() { return lastRefreshAt; } }),
  async fetch(url, o = {}) {
    const method = (o.method || 'GET').toUpperCase();
    const body = o.body == null ? null : typeof o.body === 'string' ? o.body : JSON.stringify(o.body);
    const headers = { ...(o.headers || {}) };
    if (o.body != null && typeof o.body !== 'string' && !Object.keys(headers).some(k => k.toLowerCase() === 'content-type')) headers['Content-Type'] = 'application/json';
    const key = method + ' ' + url + ' ' + (body || '');
    const ttl = +o.ttl || 0;
    if (ttl > 0) { const c = fetchCache.get(key); if (c && now() - c.at < ttl * 1000) return wrapResponse(c.r); }
    const r = await call('fetch', { url: String(url), method, headers, body });
    if (ttl > 0) fetchCache.set(key, { at: now(), r });
    return wrapResponse(r);
  },
  stocks: {
    async quote(symbols) { const one = typeof symbols === 'string' && !symbols.includes(','); const r = await call('stocks.quote', { symbols: list(symbols).map(s => s.toUpperCase()) }); return one ? (r && r[0]) || null : r || []; },
    async history(symbol, o = {}) { return toMsCandles(await call('stocks.history', { symbol: String(symbol).toUpperCase(), range: o.range || '1mo', interval: o.interval || '1d' })); },
    search: q => call('stocks.search', { q: String(q) }),
  },
  news: {
    search: (q, o = {}) => call('news.search', { q: String(q), days: o.days || 7, limit: o.limit || 10 }),
    forSymbol: (symbol, o = {}) => call('news.forSymbol', { symbol: String(symbol).toUpperCase(), days: o.days || 7, limit: o.limit || 10 }),
  },
  search: (q, o = {}) => call('search', { q: String(q), count: o.count || 8 }),
  state: {
    get: async k => k == null ? clone(ST.data) : clone(ST.data[k]),
    peek: k => k == null ? clone(ST.data) : clone(ST.data[k]),
    set(k, v) { if (v === undefined) delete ST.data[k]; else ST.data[k] = clone(v); stateChanged(k); return stateSave(); },
    patch(o) { for (const [k, v] of Object.entries(o || {})) { if (v === undefined) delete ST.data[k]; else ST.data[k] = clone(v); stateChanged(k); } return stateSave(); },
    watch(k, fn) { (ST.watch.get(k) || ST.watch.set(k, new Set()).get(k)).add(fn); return () => ST.watch.get(k).delete(fn); },
    clear() { const ks = Object.keys(ST.data); ST.data = {}; ks.forEach(stateChanged); return stateSave(); },
  },
  on(evt, fn) { if (evt === 'data' || evt === 'input') return on('data', fn); return on(evt, fn); },
  onRefresh(fn) { if (typeof fn !== 'function') return; refreshFns.push(fn); if (booted) runRefresh([fn], 'open'); },
  async refresh() { let r = null; try { r = await call('refresh', {}); } catch (e) {} await runRefresh(refreshFns, 'refresh'); return r; },
  async ask(prompt, o = {}) {
    askCount++;
    const r = await call('ask', { prompt: String(prompt), json: !!o.json, system: o.system || '', maxTokens: o.maxTokens || 1500 });
    const text = (r && r.text) || '';
    if (!o.json) return text;
    try { return JSON.parse(text); } catch (e) {}
    const m = text.match(/```(?:json)?\s*([\s\S]*?)```/) || text.match(/(\{[\s\S]*\}|\[[\s\S]*\])/);
    if (m) { try { return JSON.parse(m[1]); } catch (e) {} }
    throw new Error('The answer was not valid JSON');
  },
  agent: request => call('agent', { request: String(request) }),
  runAction: id => call('runAction', { id: String(id) }),
  ui: {
    toast: (text, o) => Film.toast(text, o),
    haptic,
    resize: heightDp => fire('ui.resize', { height: Math.round(+heightDp || 0) }),
    expand: () => fire('ui.expand', {}),
    open: url => call('ui.open', { url: String(url) }),
    copy: text => call('ui.copy', { text: String(text) }).then(() => { Film.toast('Copied'); return true; }),
    share: o => call('ui.share', typeof o === 'string' ? { text: o } : { text: String(o?.text || ''), title: o?.title || '' }),
    notify: (title, body) => call('ui.notify', { title: String(title), body: String(body || '') }),
    theme(name) { if (name) { applyTheme(name, R.dataset.scheme); fire('ui.theme', { name }); } return { name: R.dataset.theme || 'film', scheme: R.dataset.scheme || 'dark' }; },
  },
  files: {
    read: path => call('files.read', { path: String(path) }),
    write: (path, data) => call('files.write', { path: String(path), data: typeof data === 'string' ? data : JSON.stringify(data) }),
    list: (path = '') => call('files.list', { path: String(path) }),
  },
  log(...args) { const a = args.map(x => { try { return typeof x === 'string' ? x : JSON.stringify(x); } catch (e) { return String(x); } }); try { console.log('[applet]', ...a); } catch (e) {} fire('log', { level: 'info', args: a }); },
};
Object.freeze(Fitz.stocks); Object.freeze(Fitz.news); Object.freeze(Fitz.state); Object.freeze(Fitz.ui); Object.freeze(Fitz.files);
Object.defineProperty(window, 'Fitz', { value: Fitz, writable: false, configurable: false });

function applyTheme(name, scheme) {
  const t = ['film', 'ledger', 'paper', 'arcade'].includes(name) ? name : 'film';
  R.dataset.theme = t; if (scheme) R.dataset.scheme = scheme === 'light' ? 'light' : 'dark';
  setScheme(R.dataset.scheme); emit('theme', { name: t, scheme: R.dataset.scheme });
}

/* host → page entry points (non-writable so applets cannot hijack them) */
const HOST = Object.freeze({
  resolve(id, ok, payload) { const p = pending.get(id); if (!p) return; pending.delete(id); let v = null; try { v = payload == null ? null : JSON.parse(payload); } catch (e) { v = payload; } if (ok) p.res(v); else p.rej(new Error((v && v.message) || v || 'Failed')); },
  confirm(token, json) { try { hostConfirm(token, JSON.parse(json)); } catch (e) { reportError(e, 'confirm'); } },
  visible(v) { setVisible(!!v); },
  theme(name, scheme) { applyTheme(name, scheme); },
  reduce(v) { reduced = !!v; R.classList.toggle('f-reduce', reduced); },
  input(json) { let v = null; try { v = JSON.parse(json); } catch (e) {} Fitz.input = v; emit('data', v); runRefresh(refreshFns, 'data'); },
  refresh() { runRefresh(refreshFns, 'refresh'); },
  insets(bottom) { R.style.setProperty('--f-safe-bottom', (+bottom || 0) + 'px'); },
  toast(text) { Film.toast(String(text)); },
});
Object.defineProperty(window, '__filmHost', { value: HOST, writable: false, configurable: false });
Object.defineProperty(Fitz, 'input', { value: Fitz.input, writable: true, configurable: false });

function setVisible(v) {
  if (visible === v) return; visible = v;
  R.classList.toggle('f-paused', !v);
  try { for (const a of D.getAnimations()) { if (!v && a.playState === 'running') { a.pause(); a.__fp = 1; } else if (v && a.__fp) { a.play(); a.__fp = 0; } } } catch (e) {}
  emit('visible', v);
}
D.addEventListener('visibilitychange', () => setVisible(D.visibilityState === 'visible'));

/* ================================================= no native popups, no navigation (§7.1) ================================================= */
window.alert = m => { Film.alert(String(m ?? '')); };
window.confirm = m => { reportError(new Error('confirm() is disabled in applets; use await Film.confirm()'), 'confirm'); return false; };
window.prompt = () => { reportError(new Error('prompt() is disabled in applets; use await Film.prompt()'), 'prompt'); return null; };
window.open = u => { if (u) Fitz.ui.open(String(u)); return null; };
window.print = () => {};
for (const k of ['RTCPeerConnection', 'webkitRTCPeerConnection', 'RTCDataChannel', 'WebSocket', 'EventSource', 'Worker', 'SharedWorker']) { try { Object.defineProperty(window, k, { value: undefined, writable: false, configurable: false }); } catch (e) {} }
D.addEventListener('click', e => {
  const a = e.target.closest && e.target.closest('a[href]');
  if (a) { e.preventDefault(); const href = a.getAttribute('href'); if (/^https?:/i.test(href)) Fitz.ui.open(a.href); }
}, true);
D.addEventListener('submit', e => e.preventDefault(), true);
const blockSelect = e => {
  const s = e.target; if (!s || s.tagName !== 'SELECT') return;
  e.preventDefault(); e.stopPropagation();
  if (e.type !== 'mousedown' && e.type !== 'pointerdown') return;
  Film.select({ title: s.getAttribute('aria-label') || s.name || 'Choose', value: s.value, options: [...s.options].map(o => ({ value: o.value, label: o.textContent })) })
    .then(v => { if (v != null && v !== s.value) { s.value = v; s.dispatchEvent(new Event('input', { bubbles: true })); s.dispatchEvent(new Event('change', { bubbles: true })); } });
};
for (const t of ['pointerdown', 'mousedown', 'keydown']) D.addEventListener(t, e => { if (t !== 'keydown' || (e.target.tagName === 'SELECT' && /^( |Enter|ArrowDown|ArrowUp)$/.test(e.key))) blockSelect(e); }, true);
D.addEventListener('click', e => { if (e.target && e.target.tagName === 'INPUT' && e.target.type === 'file') e.preventDefault(); }, true);

/* ================================================= motion primitives (§7.5) ================================================= */
const TX = { x: 1, y: 1 };
function toFrame(props, pick) {
  const f = {}; let tx = null;
  for (const [k, raw] of Object.entries(props)) {
    const v = Array.isArray(raw) ? raw[pick] : (pick === 0 ? null : raw);
    if (v == null) continue;
    if (TX[k]) { tx = tx || { x: 0, y: 0 }; tx[k] = typeof v === 'number' ? v + 'px' : v; }
    else if (k === 'scale') f.scale = String(v);
    else if (k === 'rotate') f.rotate = typeof v === 'number' ? v + 'deg' : v;
    else f[k] = v;
  }
  if (tx) f.translate = `${tx.x} ${tx.y}`;
  return f;
}
function animate(el, props, o = {}) {
  if (!el || !el.animate) return Promise.resolve();
  const sp = o.ms ? { ms: o.ms, easing: o.ease || 'ease-out' } : springOf(o.preset);
  const from = toFrame(props, 0), to = toFrame(props, 1);
  const frames = Object.keys(from).length ? [from, to] : [to];
  const a = el.animate(frames, { duration: reduced ? Math.min(150, sp.ms) : sp.ms, easing: reduced ? 'ease-out' : sp.easing, delay: reduced ? 0 : (o.delay || 0), fill: 'both', iterations: sp.drift && !reduced ? (o.iterations ?? Infinity) : 1, direction: sp.drift ? 'alternate' : 'normal' });
  if (!visible) { a.pause(); a.__fp = 1; }
  return a.finished.then(() => { if (o.keep !== false) { try { a.commitStyles(); } catch (e) {} } a.cancel(); return el; }, () => el);
}
const spring = (el, props, preset) => animate(el, props, { preset });
const tween = (el, props, ms = 300, ease = 'ease-out') => animate(el, props, { ms, ease });

const ANIMS = {
  rise: { opacity: [0, 1], y: [14, 0] },
  fade: { opacity: [0, 1] },
  pop: { opacity: [0, 1], scale: [0.6, 1] },
  jelly: { scale: ['1.18 0.82', '1 1'], opacity: [0.4, 1] },
  'slide-l': { opacity: [0, 1], x: [-28, 0] },
  'slide-r': { opacity: [0, 1], x: [28, 0] },
  flip: { opacity: [0, 1], transform: ['perspective(600px) rotateX(-75deg)', 'perspective(600px) rotateX(0deg)'] },
  'blur-in': { opacity: [0, 1], filter: ['blur(10px)', 'blur(0px)'] },
};
function playAnim(el, name, delay = 0) {
  if (!el || !el.animate) return Promise.resolve();
  el.classList.remove('f-pre');
  if (reduced) return animate(el, { opacity: [0, 1] }, { ms: 150, delay: 0, keep: false });
  if (name === 'draw') return drawAnim(el, delay);
  if (name === 'type') return typeAnim(el, delay);
  const p = ANIMS[name] || ANIMS.rise;
  const preset = name === 'jelly' ? 'jelly' : name === 'fade' || name === 'blur-in' ? 'gentle' : undefined;
  return animate(el, p, { preset, delay, keep: false });
}
function drawAnim(el, delay) {
  const paths = el.matches('path,line,polyline,circle,rect') ? [el] : [...el.querySelectorAll('path,line,polyline,circle,rect')];
  if (!paths.length) return animate(el, { clipPath: ['inset(0 100% 0 0)', 'inset(0 0% 0 0)'] }, { ms: 600, ease: 'cubic-bezier(.4,0,.2,1)', delay, keep: false });
  return Promise.all(paths.map(p => { let L = 300; try { L = p.getTotalLength(); } catch (e) {} return animate(p, { strokeDasharray: [`${L} ${L}`, `${L} ${L}`], strokeDashoffset: [L, 0] }, { ms: 700, ease: 'cubic-bezier(.4,0,.2,1)', delay, keep: false }); }));
}
function typeAnim(el, delay) {
  const text = el.textContent; if (!text) return Promise.resolve();
  const per = clamp(1200 / text.length, 12, 40);
  return new Promise(res => {
    el.textContent = '';
    const t0 = performance.now() + delay;
    const tick = t => { const n = Math.floor((t - t0) / per); el.textContent = text.slice(0, Math.max(0, n)); if (n < text.length) requestAnimationFrame(tick); else { el.textContent = text; res(el); } };
    requestAnimationFrame(tick); setTimeout(() => { if (el.textContent !== text) { el.textContent = text; res(el); } }, delay + per * text.length + 300);
  });
}
function stagger(els, name = 'rise', gap) {
  const g = gap ?? themeStagger();
  return Promise.all([...els].map((el, i) => playAnim(el, name, reduced ? 0 : i * g)));
}
async function timeline(steps) {
  const t0 = performance.now(); const runs = [];
  for (const s of steps) {
    if (typeof s === 'function') { runs.push(Promise.resolve(s())); continue; }
    const at = s.at ?? 0; const dt = at - (performance.now() - t0);
    if (dt > 0) await wait(dt);
    const els = s.els ? [...s.els] : [s.el];
    const p = s.props ? Promise.all(els.map((el, i) => animate(el, s.props, { preset: s.preset, ms: s.ms, ease: s.ease, delay: (s.stagger || 0) * i }))) : stagger(els, s.anim || 'rise', s.stagger || 0);
    runs.push(p); if (s.await) await p;
  }
  return Promise.all(runs);
}
function rootEl() { return D.getElementById('f-root') || D.body; }
/** FLIP: animate every element moved by a DOM change made in fn. New elements pop in. */
async function flip(fn, scope) {
  const root = scope || rootEl();
  const before = new Map();
  for (const el of root.querySelectorAll('*')) { if (el.closest('f-chart canvas')) continue; const r = el.getBoundingClientRect(); if (r.width || r.height) before.set(el, r); }
  const res = fn && fn(); if (res && res.then) await res;
  flushStore();
  await Promise.resolve();
  if (reduced) return;
  const deltas = new Map();
  for (const el of root.querySelectorAll('*')) {
    const b = before.get(el); const r = el.getBoundingClientRect();
    if (!b) { if ((r.width || r.height) && el.parentElement && before.has(el.parentElement)) playAnim(el, 'pop'); continue; }
    const dx = b.left - r.left, dy = b.top - r.top; deltas.set(el, [dx, dy]);
    let p = el.parentElement, pd = [0, 0]; while (p && p !== root) { const d = deltas.get(p); if (d) { pd = d; break; } p = p.parentElement; }
    const rx = dx - pd[0], ry = dy - pd[1];
    if (Math.abs(rx) < 0.5 && Math.abs(ry) < 0.5) continue;
    animate(el, { x: [rx, 0], y: [ry, 0] }, { keep: false });
  }
}
function count(el, to, o = {}) {
  if (el && el.tagName === 'F-NUMBER') { el.value = to; return; }
  const from = o.from ?? num(String(el.textContent).replace(/[^\d.-]/g, ''), 0);
  const sp = springOf(o.preset); const t0 = performance.now(); const ms = reduced ? 0 : sp.ms;
  const f = v => o.format ? fmt(v, o.format, o) : fmt(v, 'number', o);
  const step = t => { const p = ms ? clamp((t - t0) / ms, 0, 1) : 1; el.textContent = f(lerp(from, to, sp.fn(p))); if (p < 1) requestAnimationFrame(step); else el.textContent = f(to); };
  requestAnimationFrame(step); setTimeout(() => { el.textContent = f(to); }, ms + 200);
}
const shake = el => reduced ? Promise.resolve() : (el.animate([{ translate: '0 0' }, { translate: '-8px 0' }, { translate: '8px 0' }, { translate: '-6px 0' }, { translate: '5px 0' }, { translate: '-2px 0' }, { translate: '0 0' }], { duration: 420, easing: 'ease-out' }).finished);
const pulse = el => reduced ? Promise.resolve() : el.animate([{ scale: '1' }, { scale: '1.07' }, { scale: '1' }], { duration: 360, easing: 'ease-in-out' }).finished;
const jelly = el => reduced ? Promise.resolve() : animate(el, { scale: ['1.16 0.86', '1 1'] }, { preset: 'jelly', keep: false });

function confetti(origin, o = {}) {
  if (reduced) { if (origin && origin.nodeType) pulse(origin); return; }
  const cv = mk('canvas', 'f-confetti-cv'); D.body.appendChild(cv);
  const dpr = devicePixelRatio || 1; const W = innerWidth, H = innerHeight; cv.width = W * dpr; cv.height = H * dpr;
  const g = cv.getContext('2d'); g.scale(dpr, dpr);
  let ox = W / 2, oy = H * 0.35;
  if (origin && origin.getBoundingClientRect) { const r = origin.getBoundingClientRect(); ox = r.left + r.width / 2; oy = r.top + r.height / 2; }
  else if (origin && origin.x != null) { ox = origin.x; oy = origin.y; }
  const cols = ['--f-c1', '--f-c2', '--f-c3', '--f-c4', '--f-c5'].map(v => cssVar(v)).filter(Boolean);
  const n = o.count || 90; const ps = [];
  for (let i = 0; i < n; i++) { const a = -Math.PI / 2 + (Math.random() - 0.5) * Math.PI * 1.1; const v = 6 + Math.random() * 9; ps.push({ x: ox, y: oy, vx: Math.cos(a) * v, vy: Math.sin(a) * v, r: Math.random() * Math.PI, vr: (Math.random() - 0.5) * 0.4, w: 5 + Math.random() * 6, h: 3 + Math.random() * 4, c: cols[i % cols.length] || '#FFC93C' }); }
  const t0 = performance.now();
  const step = t => {
    const age = t - t0; g.clearRect(0, 0, W, H);
    for (const p of ps) { p.vy += 0.32; p.vx *= 0.985; p.x += p.vx; p.y += p.vy; p.r += p.vr; g.save(); g.globalAlpha = clamp(1 - (age - 1200) / 600, 0, 1); g.translate(p.x, p.y); g.rotate(p.r); g.fillStyle = p.c; g.fillRect(-p.w / 2, -p.h / 2, p.w, p.h); g.restore(); }
    if (age < 1800) requestAnimationFrame(step); else cv.remove();
  };
  requestAnimationFrame(step); setTimeout(() => cv.remove(), 2600); haptic('confirm');
}
/** Gestures: drag(dx, dy, phase, e), swipe(dir, e), longpress(e), tap(e). Returns a disposer. */
function gesture(el, h = {}) {
  let st = null, lp = 0;
  const down = e => {
    if (e.button > 0) return;
    st = { x: e.clientX, y: e.clientY, t: performance.now(), id: e.pointerId, moved: false, axis: null };
    if (h.longpress) lp = setTimeout(() => { if (st && !st.moved) { st.long = true; haptic('long'); h.longpress(e); } }, 480);
  };
  const move = e => {
    if (!st || e.pointerId !== st.id) return;
    const dx = e.clientX - st.x, dy = e.clientY - st.y;
    if (!st.moved && Math.hypot(dx, dy) > 8) { st.moved = true; clearTimeout(lp); st.axis = Math.abs(dx) > Math.abs(dy) ? 'x' : 'y'; if (h.drag) { try { el.setPointerCapture(e.pointerId); } catch (x) {} h.drag(0, 0, 'start', e); } }
    if (st.moved && h.drag) h.drag(dx, dy, 'move', e);
  };
  const up = e => {
    if (!st || e.pointerId !== st.id) return; clearTimeout(lp);
    const dx = e.clientX - st.x, dy = e.clientY - st.y, dt = performance.now() - st.t;
    if (st.moved) {
      if (h.drag) h.drag(dx, dy, e.type === 'pointercancel' ? 'cancel' : 'end', e);
      const v = Math.hypot(dx, dy) / Math.max(dt, 1);
      if (h.swipe && e.type !== 'pointercancel' && (v > 0.45 || Math.hypot(dx, dy) > 80)) h.swipe(Math.abs(dx) > Math.abs(dy) ? (dx > 0 ? 'right' : 'left') : (dy > 0 ? 'down' : 'up'), e);
    } else if (!st.long && h.tap && e.type === 'pointerup') h.tap(e);
    st = null;
  };
  el.addEventListener('pointerdown', down); el.addEventListener('pointermove', move); el.addEventListener('pointerup', up); el.addEventListener('pointercancel', up);
  return () => { el.removeEventListener('pointerdown', down); el.removeEventListener('pointermove', move); el.removeEventListener('pointerup', up); el.removeEventListener('pointercancel', up); };
}

/* Squish (§6.4) — host invariant on every pressable: 0.94 on down (Snap), release overshoots to 1.03 then settles (Jelly). */
const PRESSABLE = 'f-button,f-icon-button,f-chip,f-card[pressable],f-item[pressable],f-item[href],f-news,[on-tap],f-toggle,f-check,f-radio,f-refresh,f-stepper button,.f-opt,.f-seg>button,f-select .f-field,f-date .f-field,button,[pressable]';
let squished = null;
function squishDown(e) {
  if (e.button > 0) return;
  const el = e.target.closest && e.target.closest(PRESSABLE);
  if (!el || el.hasAttribute('disabled') || el.closest('f-host-chrome')) return;
  squished = { el, x: e.clientX, y: e.clientY, id: e.pointerId };
  if (reduced) return;
  el.__sq && el.__sq.cancel();
  el.__sq = el.animate([{ scale: getComputedStyle(el).scale === 'none' ? '1' : getComputedStyle(el).scale }, { scale: '0.94' }], { duration: SPRINGS.snap.ms, easing: SPRINGS.snap.easing, fill: 'forwards' });
}
function squishUp(e) {
  const s = squished; if (!s || e.pointerId !== s.id) return; squished = null;
  const tap = e.type === 'pointerup' && Math.hypot(e.clientX - s.x, e.clientY - s.y) < 12;
  if (tap) haptic('tick');
  if (reduced) return;
  s.el.__sq && s.el.__sq.cancel();
  const j = SPRINGS.jelly;
  s.el.__sq = s.el.animate([{ scale: '0.94', offset: 0 }, { scale: '1.03', offset: 0.14, easing: j.easing }, { scale: '1', offset: 1 }], { duration: 110 + j.ms * 0.8, easing: 'linear' });
  s.el.__sq.finished.then(() => { s.el.__sq = null; }, () => {});
}
function squishMove(e) { const s = squished; if (s && e.pointerId === s.id && Math.hypot(e.clientX - s.x, e.clientY - s.y) > 12) { squished = null; if (s.el.__sq) { s.el.__sq.cancel(); s.el.__sq = s.el.animate([{ scale: '0.94' }, { scale: '1' }], { duration: 180, easing: 'ease-out' }); } } }
window.addEventListener('pointerdown', squishDown, true);
window.addEventListener('pointerup', squishUp, true);
window.addEventListener('pointercancel', squishUp, true);
window.addEventListener('pointermove', squishMove, { capture: true, passive: true });

/* ================================================= reactive store (§7.3) ================================================= */
const RAW = Symbol('raw');
let curEffect = null;
const keyDeps = new Map();
let dirty = new Set(), flushQueued = false, store = null, storeRaw = null, persistKeys = null, persistAll = false;
const proxyCache = new WeakMap();
function track(k) { if (!curEffect) return; curEffect.deps.add(k); (keyDeps.get(k) || keyDeps.set(k, new Set()).get(k)).add(curEffect); }
function trigger(k) { dirty.add(k); if (!flushQueued) { flushQueued = true; queueMicrotask(flushStore); } }
function unwrap(v) { return v && typeof v === 'object' && v[RAW] ? v[RAW] : v; }
function deep(obj, root) {
  if (obj === null || typeof obj !== 'object' || obj instanceof Date || obj instanceof Node || ArrayBuffer.isView(obj)) return obj;
  let m = proxyCache.get(obj); if (!m) proxyCache.set(obj, m = new Map());
  let p = m.get(root);
  if (!p) {
    p = new Proxy(obj, {
      get(t, k, r) { if (k === RAW) return t; track(root); return deep(Reflect.get(t, k, r), root); },
      set(t, k, v) { const old = t[k]; v = unwrap(v); if (old === v && k !== 'length') return true; t[k] = v; trigger(root); return true; },
      deleteProperty(t, k) { delete t[k]; trigger(root); return true; },
      has(t, k) { track(root); return k in t; },
      ownKeys(t) { track(root); return Reflect.ownKeys(t); },
    });
    m.set(root, p);
  }
  return p;
}
function makeStore(raw) {
  storeRaw = raw;
  return new Proxy(raw, {
    get(t, k) { if (k === RAW) return t; if (typeof k === 'symbol') return t[k]; track(k); return deep(t[k], k); },
    set(t, k, v) { v = unwrap(v); if (t[k] === v && (v === null || typeof v !== 'object')) return true; t[k] = v; trigger(k); return true; },
    deleteProperty(t, k) { delete t[k]; trigger(k); return true; },
    has(t, k) { if (typeof k !== 'string') return false; if (k in t) { track(k); return true; } if (curEffect && !(k in window)) track(k); return false; },
    ownKeys(t) { track('*'); return Reflect.ownKeys(t); },
  });
}
function ensureStore() { if (!store) store = makeStore({}); return store; }
let persistTimer = 0; const persistDirty = new Set();
function flushStore() {
  flushQueued = false;
  for (let guard = 0; dirty.size && guard < 20; guard++) {
    const keys = [...dirty]; dirty.clear();
    const run = new Set();
    for (const k of keys) { const s = keyDeps.get(k); if (s) s.forEach(e => run.add(e)); const all = keyDeps.get('*'); if (all) all.forEach(e => run.add(e)); if (persistAll || (persistKeys && persistKeys.has(k))) persistDirty.add(k); }
    for (const e of run) e.run();
    emit('store', keys);
  }
  if (persistDirty.size) { clearTimeout(persistTimer); persistTimer = setTimeout(() => { const o = {}; for (const k of persistDirty) o[k] = storeRaw[k] === undefined ? undefined : clone(storeRaw[k]); persistDirty.clear(); Fitz.state.patch(o).catch(() => {}); }, 250); }
}
class Effect {
  constructor(fn, el) { this.fn = fn; this.el = el; this.deps = new Set(); this.alive = true; this.seen = false; }
  run() {
    if (!this.alive) return;
    if (this.el) { if (this.el.isConnected) this.seen = true; else if (this.seen) { this.dispose(); return; } }
    for (const k of this.deps) keyDeps.get(k)?.delete(this);
    this.deps.clear();
    const prev = curEffect; curEffect = this;
    try { this.fn(); } catch (e) { if (e instanceof ReferenceError) { try { console.warn('[film] binding:', e.message); } catch (x) {} } else reportError(e, 'binding'); } finally { curEffect = prev; }
  }
  dispose() { this.alive = false; for (const k of this.deps) keyDeps.get(k)?.delete(this); this.deps.clear(); }
}
function effect(fn, el) { const e = new Effect(fn, el); e.run(); return e; }

/** Film.store(initial, {persist: [...] | true}) — one reactive store per applet; persisted keys restore from Fitz.state before first paint. */
function createStore(initial = {}, o = {}) {
  ensureStore();
  if (o.persist === true) persistAll = true;
  else if (o.persist) { persistKeys = persistKeys || new Set(); list(o.persist).forEach(k => persistKeys.add(k)); }
  for (const [k, v] of Object.entries(initial || {})) {
    const saved = (persistAll || persistKeys?.has(k)) && Object.prototype.hasOwnProperty.call(ST.data, k) ? clone(ST.data[k]) : undefined;
    if (!(k in storeRaw) || saved !== undefined) store[k] = saved !== undefined ? saved : v;
  }
  if (persistAll) for (const k of Object.keys(ST.data)) if (!(k in storeRaw) && !k.startsWith('_film')) store[k] = clone(ST.data[k]);
  return store;
}

/* ---------------- expressions ---------------- */
const exprCache = new Map();
function compile(src, stmt) {
  const key = (stmt ? 'S' : 'E') + src; let f = exprCache.get(key);
  if (f) return f;
  try {
    f = stmt ? new Function('$s', '$l', '$event', `with($s){with($l){const __r=(${src});if(typeof __r==='function')return __r.call($s,$event,$l.$item);return __r;}}`)
             : new Function('$s', '$l', `with($s){with($l){return (${src});}}`);
  } catch (e) {
    if (!stmt) throw e;
    f = new Function('$s', '$l', '$event', `with($s){with($l){${src}\n}}`);
  }
  exprCache.set(key, f); return f;
}
const evalExpr = (src, L) => compile(src, false)(ensureStore(), L || EMPTY);
const runStmt = (src, L, ev) => compile(src, true)(ensureStore(), L || EMPTY, ev);
const EMPTY = Object.freeze(Object.create(null));
const strip = v => { const m = /^\s*\{([\s\S]*)\}\s*$/.exec(v); return m && !/^\s*["']/.test(m[1]) ? m[1] : null; };
function template(v) {
  const parts = []; let i = 0; const re = /\{([^{}]+)\}/g; let m;
  while ((m = re.exec(v))) { if (m.index > i) parts.push(v.slice(i, m.index)); parts.push({ e: m[1] }); i = re.lastIndex; }
  if (i < v.length) parts.push(v.slice(i));
  return L => parts.map(p => { if (typeof p === 'string') return p; const r = evalExpr(p.e, L); return r == null ? '' : typeof r === 'object' ? JSON.stringify(r) : r; }).join('');
}
const isJsonish = v => /^\s*(\[|\{\s*["'\[{}])/.test(v);

/* ---------------- binding scan ---------------- */
const SKIP_TEXT = new Set(['SCRIPT', 'STYLE', 'TEMPLATE', 'TEXTAREA', 'PRE', 'CODE', 'F-CODE', 'F-MD', 'SVG', 'CANVAS']);
const DIRECTIVES = new Set(['bind', 'show', 'hide', 'each', 'key', 'anim', 'delay', 'stagger', 'on']);
function setText(el, v) { const s = v == null ? '' : typeof v === 'object' ? JSON.stringify(v) : String(v); if (el._setText) el._setText(v, s); else if (el.textContent !== s) el.textContent = s; }
function bindValueGet(el) { return el._bindGet ? el._bindGet() : el.value; }
function bindValueSet(el, v) { if (el._bindSet) el._bindSet(v); else if ('value' in el) { if (el.value !== v) el.value = v == null ? '' : v; } else setText(el, v); }
function pathGet(path, L) { return evalExpr(path, L); }
function pathSet(path, v, L) {
  const s = ensureStore(); const parts = path.split('.');
  if (parts.length === 1 && !(L && path in L)) { s[path] = v; return; }
  let o = L && parts[0] in L ? L[parts[0]] : s[parts[0]];
  for (let i = 1; i < parts.length - 1; i++) o = o?.[parts[i]];
  if (o && parts.length > 1) o[parts[parts.length - 1]] = v;
}
const SKIP_SEL = 'script,style,template,textarea,pre,code,f-code,f-md,svg';
function scan(node, L) {
  if (node.nodeType === 3) {
    if (/\{[^{}]+\}/.test(node.data) && !(node.parentElement && node.parentElement.closest(SKIP_SEL))) { const t = template(node.data); const orig = node.data; effect(() => { try { node.data = t(L); } catch (e) { node.data = orig; } }, node.parentElement); }
    return;
  }
  if (node.nodeType !== 1 && node.nodeType !== 11) return;
  if (node.nodeType === 1) {
    const tag = node.tagName;
    if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'TEMPLATE' || tag === 'F-HOST-CHROME') return;
    const fg = node.getAttribute('fg'); if (fg != null && fg !== 'body' && fg !== 'wrap') return;
    bindEl(node, L);
    if (node.hasAttribute('each') || SKIP_TEXT.has(tag)) return;
  }
  for (const c of [...node.childNodes]) scan(c, L);
}
function bindEl(el, L) {
  if (el.__bound === L) return; el.__bound = L;
  if (el.hasAttribute('each')) { setupEach(el, L); }
  for (const { name, value } of [...el.attributes]) {
    if (name === 'bind') setupBind(el, value.trim(), L);
    else if (name === 'text' && !(el.constructor.observedAttributes || []).includes('text')) { if (!/\{[^{}]+\}/.test(value)) continue; const ex = strip(value); const f = ex != null ? (l => evalExpr(ex, l)) : template(value); effect(() => setText(el, f(L)), el); }
    else if (name === 'show' || name === 'hide') { const ex = strip(value) ?? value; let first = true; effect(() => { let v = !!evalExpr(ex, L); if (name === 'hide') v = !v; toggleShow(el, v, first); first = false; }, el); }
    else if (name.startsWith('on-')) { const ev = name.slice(3) === 'tap' ? 'click' : name.slice(3); const sel = '[' + name + ']'; el.addEventListener(ev, e => { if (e.target.closest && e.target.closest(sel) !== el) return; try { const r = runStmt(value, L, e); if (r && r.catch) r.catch(x => reportError(x, name)); } catch (x) { reportError(x, name); } flushStore(); }); }
    else if (!DIRECTIVES.has(name) && /\{[^{}]+\}/.test(value) && !isJsonish(value)) { const t = template(value); const ex = strip(value); effect(() => { let v; try { v = ex != null ? evalExpr(ex, L) : t(L); } catch (e) { v = ''; } const s = v == null || v === false ? null : typeof v === 'object' ? JSON.stringify(v) : String(v); if (s == null) { if (el.hasAttribute(name)) el.removeAttribute(name); } else if (el.getAttribute(name) !== s) el.setAttribute(name, s); }, el); }
  }
}
function toggleShow(el, v, first) {
  if (v) { if (el.hidden || el.style.display === 'none') { el.hidden = false; el.style.display = ''; if (!first) playAnim(el, reduced ? 'fade' : 'rise'); } }
  else if (!el.hidden) { if (first || reduced) el.hidden = true; else animate(el, { opacity: [1, 0] }, { ms: 140, keep: false }).then(() => { el.hidden = true; }); }
}
function setupBind(el, path, L) {
  effect(() => { const v = pathGet(path, L); if (el.__binding) return; bindValueSet(el, v); }, el);
  const w = e => { if (e.target !== el) return; el.__binding = true; try { pathSet(path, bindValueGet(el), L); flushStore(); } finally { el.__binding = false; } };
  el.addEventListener('input', w); el.addEventListener('change', w);
}
/* each="item in key" | "(item, i) in expr"; key="field" optional */
function setupEach(el, L) {
  const m = /^\s*\(?\s*([\w$]+)\s*(?:,\s*([\w$]+))?\s*\)?\s+(?:in|of)\s+([\s\S]+)$/.exec(el.getAttribute('each'));
  if (!m) { reportError(new Error('Bad each="' + el.getAttribute('each') + '"'), 'each'); return; }
  const [, itemName, idxName = '$index', src] = m;
  const keyField = el.getAttribute('key');
  const tpl = D.createDocumentFragment();
  for (const c of [...el.childNodes]) { if (c.nodeType === 1 && c.hasAttribute('fg')) { c.remove(); continue; } if (c.nodeType === 1 || (c.nodeType === 3 && c.data.trim())) tpl.appendChild(c); else c.remove(); }
  const rows = new Map(); let firstRender = true; let emptyEl = null;
  el.__each = true;
  effect(() => {
    let arr = evalExpr(src, L);
    if (arr == null) arr = []; else if (typeof arr === 'number') arr = Array.from({ length: arr }, (_, i) => i); else if (!Array.isArray(arr) && typeof arr === 'object') arr = Object.entries(arr).map(([key, value]) => ({ key, value }));
    const items = [...arr];
    const seen = new Map(); const next = [];
    items.forEach((item, i) => {
      const raw = unwrap(item);
      let k = keyField ? raw?.[keyField] : raw && typeof raw === 'object' ? (raw.id ?? raw.key ?? raw.symbol ?? raw.name ?? raw.title ?? i) : raw;
      k = String(k); if (seen.has(k)) k += '#' + i; seen.set(k, 1);
      let row = rows.get(k);
      if (!row) {
        const locals = Object.assign(Object.create(L || null), { [itemName]: item, [idxName]: i, $item: item });
        const frag = tpl.cloneNode(true); const nodes = [...frag.childNodes];
        row = { k, locals, nodes, fresh: true }; rows.set(k, row);
        for (const nd of nodes) if (nd.nodeType === 1) scan(nd, locals); else if (nd.nodeType === 3) scan(nd, locals);
      } else { row.locals[itemName] = item; row.locals[idxName] = i; row.locals.$item = item; }
      next.push(row);
    });
    const keep = new Set(next.map(r => r.k));
    const prevRects = new Map();
    if (!firstRender && !reduced) for (const r of rows.values()) if (keep.has(r.k) && !r.fresh) for (const nd of r.nodes) if (nd.nodeType === 1) prevRects.set(nd, nd.getBoundingClientRect());
    for (const [k, r] of [...rows]) if (!keep.has(k)) {
      rows.delete(k);
      for (const nd of r.nodes) { if (nd.nodeType !== 1 || reduced || firstRender || !nd.isConnected) { nd.remove(); continue; } nd.__leaving = true; const hgt = nd.offsetHeight; nd.style.overflow = 'hidden'; nd.animate([{ height: hgt + 'px', opacity: 1, scale: '1' }, { height: '0px', opacity: 0, scale: '1.02 0.6' }], { duration: 220, easing: 'ease-in' }).finished.then(() => nd.remove(), () => nd.remove()); }
    }
    let cursor = el.firstChild;
    const advance = () => { while (cursor && (cursor.__leaving || (cursor.nodeType === 1 && cursor.hasAttribute('fg')))) cursor = cursor.nextSibling; };
    let freshIdx = 0;
    for (const r of next) {
      for (const nd of r.nodes) { advance(); if (cursor === nd) cursor = cursor.nextSibling; else el.insertBefore(nd, cursor); }
    }
    for (const r of next) {
      if (r.fresh) { r.fresh = false; for (const nd of r.nodes) if (nd.nodeType === 1) { const anim = el.getAttribute('anim') || (firstRender ? null : 'rise'); if (anim && booted) playAnim(nd, anim, firstRender ? freshIdx * (+el.getAttribute('stagger') || themeStagger()) : 0); else if (anim && !booted) nd.classList.add('f-pre'), nd.dataset.fAnim = anim, nd.dataset.fDelay = freshIdx * (+el.getAttribute('stagger') || themeStagger()); } freshIdx++; }
      else for (const nd of r.nodes) { const b = prevRects.get(nd); if (b) { const a = nd.getBoundingClientRect(); const dy = b.top - a.top; if (Math.abs(dy) > 1) animate(nd, { y: [dy, 0] }, { keep: false }); } }
    }
    if (el.hasAttribute('empty')) {
      if (!next.length && !emptyEl) { emptyEl = mk('f-empty'); emptyEl.setAttribute('fg', ''); emptyEl.setAttribute('title', el.getAttribute('empty')); el.appendChild(emptyEl); }
      else if (next.length && emptyEl) { emptyEl.remove(); emptyEl = null; }
    }
    el.toggleAttribute('data-empty', !next.length);
    firstRender = false;
    el.dispatchEvent(new CustomEvent('render', { detail: { count: next.length } }));
  }, el);
}

/* ---------------- anim attributes ---------------- */
let viewIO = null;
function setupAnims(root) {
  const els = [...root.querySelectorAll('[anim],[stagger]')]; if (root.hasAttribute && (root.hasAttribute('anim') || root.hasAttribute('stagger'))) els.unshift(root);
  for (const el of els) {
    if (el.__animSetup) continue; el.__animSetup = true;
    const name = el.getAttribute('anim'); const trig = el.getAttribute('on') || 'load'; const delay = +el.getAttribute('delay') || 0;
    const st = el.getAttribute('stagger');
    if (st != null && !el.__each) {
      const gap = st === '' ? themeStagger() : +st; const kids = [...el.children].filter(c => !/^(SCRIPT|STYLE|TEMPLATE)$/.test(c.tagName) && !c.hidden);
      const run = () => kids.forEach((c, i) => playAnim(c, c.getAttribute('anim') || name || 'rise', delay + (reduced ? 0 : i * gap)));
      kids.forEach(c => { c.__animSetup = true; });
      if (trig === 'view') { kids.forEach(c => c.classList.add('f-pre')); observeView(el, run); } else run();
      continue;
    }
    if (!name) continue;
    if (trig === 'load') playAnim(el, name, delay);
    else if (trig === 'view') { el.classList.add('f-pre'); observeView(el, () => playAnim(el, name, delay)); }
    else if (trig === 'tap') el.addEventListener('click', () => playAnim(el, name, 0));
    else if (trig === 'change') { el.addEventListener('change', () => playAnim(el, name, 0)); el.__animOnChange = name; }
  }
  for (const el of root.querySelectorAll('.f-pre[data-f-anim]')) { playAnim(el, el.dataset.fAnim, +el.dataset.fDelay || 0); delete el.dataset.fAnim; }
}
function observeView(el, fn) {
  if (!('IntersectionObserver' in window)) { fn(); return; }
  if (!viewIO) viewIO = new IntersectionObserver(es => { for (const e of es) if (e.isIntersecting) { viewIO.unobserve(e.target); const f = e.target.__onView; e.target.__onView = null; f && f(); } }, { threshold: 0.2 });
  el.__onView = fn; viewIO.observe(el);
}
function changed(el) { if (el.__animOnChange) playAnim(el, el.__animOnChange, 0); }

/* ================================================= icons (2px round stroke, arcs and dots) ================================================= */
const ICONS = {
  'arrow-up': 'M12 19V5M5 12l7-7 7 7', 'arrow-down': 'M12 5v14M19 12l-7 7-7-7', 'arrow-right': 'M5 12h14M12 5l7 7-7 7', 'arrow-left': 'M19 12H5M12 19l-7-7 7-7',
  'chevron-right': 'M9 6l6 6-6 6', 'chevron-left': 'M15 6l-6 6 6 6', 'chevron-down': 'M6 9l6 6 6-6', 'chevron-up': 'M6 15l6-6 6 6',
  plus: 'M12 5v14M5 12h14', minus: 'M5 12h14', x: 'M6 6l12 12M18 6L6 18', check: 'M5 12.5l4.5 4.5L19 7.5',
  search: 'M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14zM20 20l-4-4', refresh: 'M20 11a8 8 0 1 0-2.3 5.7M20 4v7h-7',
  settings: 'M4 7h9M17 7h3M4 17h3M11 17h9M15 5v4M9 15v4', star: 'M12 3.5l2.6 5.3 5.9.9-4.3 4.1 1 5.8L12 16.9 6.8 19.6l1-5.8L3.5 9.7l5.9-.9z',
  heart: 'M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z', bell: 'M6 16v-5a6 6 0 1 1 12 0v5l1.5 2h-15zM10 21h4',
  calendar: 'M4 6h16v14H4zM4 10h16M8 3v4M16 3v4', clock: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 7v5l3 2',
  sun: 'M12 16a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4',
  moon: 'M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z', cloud: 'M7 18a4.5 4.5 0 0 1-.5-9A6 6 0 0 1 18 9.5a4.3 4.3 0 0 1-.5 8.5z',
  rain: 'M7 14a4.5 4.5 0 0 1-.5-9A6 6 0 0 1 18 5.5a4.3 4.3 0 0 1-.5 8.5zM8 18l-1 3M12 18l-1 3M16 18l-1 3', bolt: 'M13 2L5 14h6l-1 8 8-12h-6z',
  home: 'M4 11l8-7 8 7v9h-5v-6H9v6H4z', user: 'M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21a8 8 0 0 1 16 0', mail: 'M3 6h18v12H3zM3 7l9 6 9-6',
  phone: 'M5 4h4l2 5-2.5 1.5a11 11 0 0 0 5 5L15 13l5 2v4a2 2 0 0 1-2 2A16 16 0 0 1 3 6a2 2 0 0 1 2-2', pin: 'M12 21s7-6.2 7-12a7 7 0 1 0-14 0c0 5.8 7 12 7 12zM12 11.5a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5',
  link: 'M10 14a4.5 4.5 0 0 0 6.4 0l3-3a4.5 4.5 0 0 0-6.4-6.4l-1 1M14 10a4.5 4.5 0 0 0-6.4 0l-3 3a4.5 4.5 0 0 0 6.4 6.4l1-1', copy: 'M9 9h11v11H9zM5 15H4V4h11v1',
  share: 'M12 3v12M7 8l5-5 5 5M5 13v7h14v-7', trash: 'M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3', edit: 'M4 20h4L19 9l-4-4L4 16zM14 6l4 4',
  info: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 11v5M12 8v.01', alert: 'M12 3l10 18H2zM12 10v4M12 17.5v.01',
  sparkle: 'M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8zM19 16l.8 2.2L22 19l-2.2.8L19 22l-.8-2.2L16 19l2.2-.8z',
  chart: 'M4 4v16h16M8 15l3-4 3 2 5-6', 'trend-up': 'M3 17l6-6 4 4 8-8M15 7h6v6', 'trend-down': 'M3 7l6 6 4-4 8 8M15 17h6v-6',
  wallet: 'M4 7h15a1 1 0 0 1 1 1v11H4a1 1 0 0 1-1-1V6a2 2 0 0 1 2-2h12v3M16 13.5h.01', cart: 'M3 4h2l2.5 11h11L21 7H6.2M9 20h.01M18 20h.01',
  music: 'M9 18V6l11-2v12M9 18a3 3 0 1 1-6 0 3 3 0 0 1 6 0zM20 16a3 3 0 1 1-6 0 3 3 0 0 1 6 0z', play: 'M7 4l13 8-13 8z', pause: 'M7 4h3v16H7zM14 4h3v16h-3z',
  send: 'M4 12l16-8-6 16-3-7z', filter: 'M4 5h16l-6 8v6l-4 2v-8z', more: 'M6 12h.01M12 12h.01M18 12h.01',
  eye: 'M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12zM12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6', lock: 'M5 11h14v10H5zM8 11V7a4 4 0 0 1 8 0v4',
  globe: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM3 12h18M12 3c3 3.5 3 14.5 0 18M12 3c-3 3.5-3 14.5 0 18',
  news: 'M4 5h13v14H6a2 2 0 0 1-2-2zM17 9h3v8a2 2 0 0 1-2 2M8 9h5M8 13h5M8 16h3', bookmark: 'M6 3h12v18l-6-4-6 4z',
  gift: 'M4 10h16v4H4zM5 14h14v7H5zM12 10v11M12 10S10 4 7.5 5.5 9 10 12 10zM12 10s2-6 4.5-4.5S15 10 12 10',
  fire: 'M12 22a7 7 0 0 0 7-7c0-4-3-6-4-10-2 2-3 4-3 6-1-1-2-2-2-4-3 2-5 5-5 8a7 7 0 0 0 7 7z', drop: 'M12 3s7 7.5 7 12a7 7 0 0 1-14 0c0-4.5 7-12 7-12z',
  wind: 'M3 8h11a3 3 0 1 0-3-3M3 12h16a3 3 0 1 1-3 3M3 16h8', flag: 'M5 21V4M5 4h12l-2 4 2 4H5',
  grid: 'M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z', list: 'M8 6h12M8 12h12M8 18h12M4 6h.01M4 12h.01M4 18h.01', dot: 'M12 12h.01',
  arch: 'M6 19v-7a6 6 0 0 1 12 0v7M9.5 15h5', 'check-circle': 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM8 12.5l3 3 5-6', 'x-circle': 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM9 9l6 6M15 9l-6 6',
  line: 'M3 17l5-6 4 3 4-7 5 5', area: 'M3 18l5-7 4 3 4-7 5 5v6zM3 18h18', bar: 'M5 20V11M10 20V5M15 20v-7M20 20V8',
  candle: 'M7 3v3M7 16v5M5 6h4v10H5zM17 5v5M17 18v3M15 10h4v8h-4z', donut: 'M12 3a9 9 0 1 1-9 9M12 3v4.5A4.5 4.5 0 1 1 7.5 12H3', spark: 'M3 15l4-4 3 3 4-6 3 3 4-4',
  tag: 'M3 12V4h8l10 10-8 8zM7.5 7.5h.01', book: 'M4 5a2 2 0 0 1 2-2h14v16H6a2 2 0 0 0-2 2zM4 21V5', target: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 16a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM12 12h.01',
  coffee: 'M4 8h13v5a6 6 0 0 1-6 6h-1a6 6 0 0 1-6-6zM17 10h1.5a2.5 2.5 0 0 1 0 5H17M8 2v3M12 2v3', car: 'M5 16h14M5 16v3h2v-3M17 16v3h2v-3M3 16l2-7h14l2 7zM7 13h.01M17 13h.01',
  plane: 'M10 20l2-6-7-3 1.5-1.5L14 11l4-6a1.5 1.5 0 0 1 2 2l-6 4 1.5 7.5L14 20l-3-7', mic: 'M12 15a3 3 0 0 0 3-3V6a3 3 0 0 0-6 0v6a3 3 0 0 0 3 3zM6 11a6 6 0 0 0 12 0M12 17v4',
};
function icon(name, cls = 'f-ic') {
  const d = ICONS[name];
  if (!d) return name ? `<span class="${cls}" style="display:grid;place-items:center;stroke:none">${esc(name)}</span>` : '';
  return `<svg class="${cls}" viewBox="0 0 24 24" aria-hidden="true"><path d="${d}"/></svg>`;
}
const BOW_SVG = `<svg class="f-bow" viewBox="${BOW_VB}" fill="none" aria-hidden="true"><path d="${BOW.wingL} ${BOW.wingR} ${BOW.creaseL} ${BOW.creaseR} ${BOW.knot}" stroke="var(--f-accent)" stroke-opacity=".6" stroke-width="2.2" stroke-linejoin="round" stroke-linecap="round"/></svg>`;
const SPIN_SVG = bowSpinSvg('mono');

/* ================================================= overlays: toast, dialog, sheet, select, date ================================================= */
let toastBox = null;
function toast(text, o = {}) {
  if (typeof o === 'string') o = { tone: o };
  if (!toastBox || !toastBox.isConnected) { toastBox = mk('div', 'f-toasts'); D.body.appendChild(toastBox); }
  const t = mk('div', 'f-toast'); if (o.tone) t.setAttribute('tone', o.tone);
  t.innerHTML = `<i></i><span>${esc(text)}</span>${o.action ? `<button>${esc(o.action)}</button>` : ''}`;
  toastBox.appendChild(t);
  while (toastBox.children.length > 3) toastBox.firstChild.remove();
  animate(t, { opacity: [0, 1], y: [24, 0], scale: [0.92, 1] }, { preset: 'bounce' });
  let closed = false;
  const close = () => { if (closed) return; closed = true; animate(t, { opacity: [1, 0], y: [0, 12] }, { ms: 160, keep: false }).then(() => t.remove()); };
  if (o.action) t.querySelector('button').addEventListener('click', () => { try { o.onAction && o.onAction(); } finally { close(); } });
  setTimeout(close, o.ms || (o.action ? 4500 : 2600));
  if (o.tone === 'bad') haptic('error');
  return close;
}
const layers = [];
function openLayer(panel, kind, onClose) {
  const layer = mk('div', 'f-layer' + (kind === 'dialog' ? ' f-dialog-wrap' : ''));
  const scrim = mk('div', 'f-scrim'); layer.append(scrim, panel); D.body.appendChild(layer);
  requestAnimationFrame(() => layer.classList.add('on'));
  if (kind === 'sheet') animate(panel, { y: ['100%', '0px'] }, { preset: 'bounce' });
  else animate(panel, { scale: [0.6, 1], opacity: [0, 1] }, { preset: 'jelly' });
  let closed = false;
  const close = v => {
    if (closed) return; closed = true; layer.classList.remove('on'); layers.splice(layers.indexOf(close), 1);
    const out = kind === 'sheet' ? animate(panel, { y: [panel.style.translate?.split(' ')[1] || '0px', '100%'] }, { ms: 200, ease: 'cubic-bezier(.4,0,1,1)', keep: false }) : animate(panel, { scale: [1, 0.6], opacity: [1, 0] }, { ms: 140, keep: false });
    out.then(() => { layer.remove(); onClose && onClose(v); });
  };
  layers.push(close);
  scrim.addEventListener('click', () => close());
  if (kind === 'sheet') {
    const grab = panel.querySelector('.f-grab, .f-sh-t') || panel;
    gesture(grab, { drag(dx, dy, ph) { if (ph === 'move') panel.style.translate = `0 ${Math.max(0, dy)}px`; else if (ph === 'end' || ph === 'cancel') { if (dy > 90) close(); else animate(panel, { y: [Math.max(0, dy) + 'px', '0px'] }, { preset: 'bounce' }); } } });
  }
  haptic('light');
  return close;
}
function sheet(o = {}) {
  const p = mk('div', 'f-sheet'); p.setAttribute('role', 'dialog');
  p.innerHTML = `<div class="f-grab"></div>${o.title ? `<div class="f-sh-t">${esc(o.title)}</div>` : ''}<div class="f-sh-b"></div>`;
  const body = p.querySelector('.f-sh-b');
  const c = o.content; if (c != null) { if (typeof c === 'string') body.innerHTML = c; else if (Array.isArray(c)) body.append(...c); else body.append(c); }
  const close = openLayer(p, 'sheet', o.onClose);
  if (typeof c === 'string') { scan(body, EMPTY); flushStore(); }
  return { el: p, body, close };
}
function dialog(o = {}) {
  return new Promise(res => {
    const p = mk('div', 'f-dialog'); p.setAttribute('role', 'alertdialog');
    p.innerHTML = `<div class="f-dl-t">${esc(o.title || '')}</div>${o.body ? `<div class="f-dl-b">${esc(o.body)}</div>` : ''}${o.input ? `<div class="f-dl-b"><div class="f-field"><input></div></div>` : ''}<div class="f-dl-a"></div>`;
    const inp = p.querySelector('input'); if (inp) { inp.placeholder = o.input.placeholder || ''; inp.value = o.input.value || ''; inp.type = o.input.type || 'text'; }
    let val;
    const close = openLayer(p, 'dialog', () => res(val));
    const acts = o.actions || [{ label: 'OK', value: true }];
    for (const a of acts) {
      const b = mk('f-button'); b.textContent = a.label; b.setAttribute('variant', a.variant || (a === acts[acts.length - 1] ? 'solid' : 'ghost')); b.setAttribute('size', 's');
      b.addEventListener('click', () => { val = inp && a.value === true ? inp.value : a.value; close(); });
      p.querySelector('.f-dl-a').appendChild(b);
    }
    if (inp) { setTimeout(() => inp.focus(), 60); inp.addEventListener('keydown', e => { if (e.key === 'Enter') { val = inp.value; close(); } }); }
  });
}
const alertDlg = (title, body) => dialog({ title: body == null ? '' : title, body: body == null ? title : body, actions: [{ label: 'OK', value: true }] }).then(() => undefined);
const confirmDlg = (title, body, o = {}) => dialog({ title, body, actions: [{ label: o.cancel || 'Cancel', value: false, variant: 'ghost' }, { label: o.ok || 'OK', value: true, variant: o.danger ? 'danger' : 'solid' }] }).then(v => v === true);
const promptDlg = (title, o = {}) => dialog({ title, body: o.body, input: { placeholder: o.placeholder, value: o.value, type: o.type }, actions: [{ label: 'Cancel', value: null, variant: 'ghost' }, { label: o.ok || 'OK', value: true }] }).then(v => v == null ? null : String(v));
function select(o = {}) {
  return new Promise(res => {
    const opts = parseOptions(o.options); let picked;
    const wrap = mk('div');
    const searchable = opts.length > 12;
    if (searchable) wrap.innerHTML = `<div class="f-field" style="margin-bottom:8px">${icon('search')}<input placeholder="Search"></div>`;
    const lst = mk('div'); wrap.appendChild(lst);
    const draw = q => { lst.innerHTML = opts.filter(x => !q || (x.label + ' ' + x.value).toLowerCase().includes(q)).map(x => `<div class="f-opt${String(x.value) === String(o.value) ? ' on' : ''}" data-v="${esc(x.value)}">${x.icon ? icon(x.icon) : ''}<span>${esc(x.label)}${x.sub ? `<div class="f-opt-s">${esc(x.sub)}</div>` : ''}</span>${String(x.value) === String(o.value) ? icon('check') : ''}</div>`).join(''); };
    draw('');
    if (searchable) wrap.querySelector('input').addEventListener('input', e => draw(e.target.value.toLowerCase()));
    const s = sheet({ title: o.title, content: wrap, onClose: () => res(picked) });
    lst.addEventListener('click', e => { const r = e.target.closest('.f-opt'); if (!r) return; picked = r.dataset.v; haptic('tick'); s.close(); });
    const on = lst.querySelector('.f-opt.on'); if (on) setTimeout(() => on.scrollIntoView({ block: 'center' }), 30);
  });
}
const ymd = d => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
const parseYmd = s => { const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(s || ''); return m ? new Date(+m[1], +m[2] - 1, +m[3]) : null; };
function datePicker(o = {}) {
  return new Promise(res => {
    const sel = parseYmd(o.value); const min = parseYmd(o.min), max = parseYmd(o.max);
    let view = new Date((sel || new Date()).getFullYear(), (sel || new Date()).getMonth(), 1); let picked;
    const cal = mk('div', 'f-cal');
    const draw = dir => {
      const y = view.getFullYear(), m = view.getMonth(); const first = (new Date(y, m, 1).getDay() + 6) % 7; const today = ymd(new Date());
      let cells = ''; for (let i = 0; i < 42; i++) { const d = new Date(y, m, 1 - first + i); const k = ymd(d); const dis = (min && d < min) || (max && d > max); cells += `<button data-d="${k}" class="${d.getMonth() !== m ? 'f-out' : ''}${k === today ? ' f-today' : ''}${sel && k === ymd(sel) ? ' on' : ''}"${dis ? ' disabled' : ''}>${d.getDate()}</button>`; }
      cal.innerHTML = `<div class="f-cal-h"><f-icon-button icon="chevron-left" variant="ghost" data-n="-1"></f-icon-button><b>${view.toLocaleDateString(undefined, { month: 'long', year: 'numeric' })}</b><f-icon-button icon="chevron-right" variant="ghost" data-n="1"></f-icon-button></div><div class="f-cal-g">${['M', 'T', 'W', 'T', 'F', 'S', 'S'].map(x => `<span>${x}</span>`).join('')}${cells}</div>`;
      if (dir) animate(cal.querySelector('.f-cal-g'), { opacity: [0, 1], x: [dir * 24, 0] }, { preset: 'snap' });
    };
    draw(0);
    cal.addEventListener('click', e => {
      const n = e.target.closest('[data-n]'); if (n) { view = new Date(view.getFullYear(), view.getMonth() + +n.dataset.n, 1); draw(+n.dataset.n); return; }
      const b = e.target.closest('button[data-d]'); if (b && !b.disabled) { picked = b.dataset.d; haptic('tick'); s.close(); }
    });
    gesture(cal, { swipe(dir) { if (dir === 'left' || dir === 'right') { const d = dir === 'left' ? 1 : -1; view = new Date(view.getFullYear(), view.getMonth() + d, 1); draw(d); } } });
    const s = sheet({ title: o.title || 'Pick a date', content: cal, onClose: () => res(picked) });
  });
}

/* ================================================= component base ================================================= */
let parsing = D.readyState === 'loading';
const parsedQueue = [];
function userNodes(el) {
  const out = [];
  for (const c of [...el.childNodes]) {
    if (c.nodeType === 1 && c.hasAttribute('fg')) { const f = c.getAttribute('fg'); if (f === 'body') out.push(...c.childNodes); else if (f === 'wrap') out.push(...userNodes(c)); c.remove(); continue; }
    out.push(c);
  }
  return out;
}
class FEl extends HTMLElement {
  connectedCallback() {
    if (!this.__init) { this.__init = true; if (parsing) { parsedQueue.push(this); return; } this.__setup(); }
    else if (this.__ready) this.mounted && this.mounted();
  }
  __setup() { if (this.__ready) return; this.__ready = true; this.__user = userNodes(this); try { this.init && this.init(); this.render && this.render(); this.mounted && this.mounted(); } catch (e) { reportError(e, this.localName); } }
  disconnectedCallback() { this.unmounted && this.unmounted(); }
  attributeChangedCallback(n, o, v) { if (this.__ready && o !== v) this.update(); }
  update() { if (this.__q) return; this.__q = true; queueMicrotask(() => { this.__q = false; if (this.__ready) { try { this.render && this.render(); } catch (e) { reportError(e, this.localName); } } }); }
  a(n, d = null) { return attr(this, n, d); }
  n(n, d = 0) { return num(this.a(n), d); }
  emit(t, detail) { this.dispatchEvent(new CustomEvent(t, { detail, bubbles: true })); }
  gen(tag, cls, html) { const e = mk(tag, cls, html); e.setAttribute('fg', ''); return e; }
}
const define = (name, cls) => { if (!customElements.get(name)) customElements.define(name, cls); };
const px = v => isNum(v) ? v + 'px' : v;

/* ---------------- layout ---------------- */
class FLayout extends FEl {
  static get observedAttributes() { return ['gap', 'pad', 'cols', 'min', 'ratio', 'size', 'height']; }
  render() {
    const s = this.style; const g = this.a('gap'); s.gap = g != null ? px(g) : '';
    const p = this.a('pad'); s.padding = p != null ? px(p) : '';
    const t = this.localName;
    if (t === 'f-grid') { const min = this.a('min'); const cols = this.n('cols', 2); s.gridTemplateColumns = min ? `repeat(auto-fill, minmax(min(${px(min)}, 100%), 1fr))` : `repeat(${cols}, minmax(0, 1fr))`; }
    if (t === 'f-split') { const r = (this.a('ratio') || '1:1').split(/[:/]/).map(x => num(x, 1)); s.gridTemplateColumns = r.map(x => `minmax(0, ${x}fr)`).join(' '); }
    if (t === 'f-spacer') { const z = this.a('size'); s.flex = z ? `0 0 ${px(z)}` : ''; s.height = z ? px(z) : ''; }
    if (t === 'f-scroll') { const h = this.a('height'); s.maxHeight = h ? px(h) : ''; }
  }
}
for (const t of ['f-stack', 'f-row', 'f-grid', 'f-split', 'f-scroll', 'f-spacer', 'f-list', 'f-timeline']) define(t, class extends FLayout {});
define('f-loader', class extends FEl { static get observedAttributes() { return ['size']; } render() { const z = this.a('size'); if (z) this.style.setProperty('--s', px(z)); if (!this.firstChild) { this.innerHTML = bowSpinSvg(); this.setAttribute('role', 'progressbar'); this.setAttribute('aria-label', this.a('label', 'Loading')); } } });
define('f-divider', class extends FEl { static get observedAttributes() { return ['label']; } render() { const l = this.a('label'); if (l != null) this.textContent = l; } });

define('f-section', class extends FEl {
  static get observedAttributes() { return ['title', 'action', 'sub']; }
  init() {
    this.h = this.gen('div', 'f-sec-h'); this.b = mk('div', 'f-sec-b'); this.b.setAttribute('fg', 'body');
    this.b.append(...this.__user); this.append(this.h, this.b);
    this.h.addEventListener('click', e => { if (e.target.closest('.f-sec-a')) this.emit('action'); });
  }
  render() {
    const a = this.a('action'), sub = this.a('sub');
    this.h.innerHTML = `<div><div class="f-sec-t">${esc(this.a('title', ''))}</div>${sub ? `<div class="f-dim" style="font-size:12px">${esc(sub)}</div>` : ''}</div>${a ? `<button class="f-sec-a">${esc(a)}</button>` : ''}`;
  }
});

/* shared segmented control: tabs, f-segmented, f-range, f-chart-type, chart switchers */
function segCtl(opts, value, onPick, o = {}) {
  const el = mk('div', 'f-seg' + (o.small ? ' f-small' : '')); el.setAttribute('role', 'tablist');
  const pill = mk('i', 'f-seg-pill'); el.appendChild(pill);
  let cur = value, items = [];
  const place = anim => {
    const b = items.find(x => x.dataset.v === String(cur)); items.forEach(x => { x.classList.toggle('on', x === b); x.setAttribute('aria-selected', x === b); });
    if (!b) { pill.style.width = '0'; return; }
    const L = b.offsetLeft, W = b.offsetWidth; if (!W) return;
    const fromL = parseFloat(pill.style.left) || 0, fromW = parseFloat(pill.style.width) || 0;
    pill.style.left = L + 'px'; pill.style.width = W + 'px';
    if (anim && fromW && !reduced && (fromL !== L)) {
      const sp = springOf(); pill.animate([{ left: fromL + 'px', width: fromW + 'px' }, { left: L + 'px', width: W + 'px' }], { duration: sp.ms, easing: sp.easing });
      pill.animate([{ scale: '1 1' }, { scale: '1.3 0.9', offset: 0.25 }, { scale: '1 1' }], { duration: SPRINGS.jelly.ms * 0.7, easing: 'ease-out' });
    }
    if (el.scrollWidth > el.clientWidth) b.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: reduced ? 'auto' : 'smooth' });
  };
  const setOptions = ops => {
    items.forEach(x => x.remove());
    items = parseOptions(ops).map(x => { const b = mk('button'); b.type = 'button'; b.dataset.v = x.value; b.setAttribute('role', 'tab'); b.innerHTML = (o.icons && ICONS[x.icon || x.value] ? icon(x.icon || x.value) + (o.labels ? `<span>${esc(x.label)}</span>` : '') : esc(x.label)); b.setAttribute('aria-label', x.label); el.appendChild(b); return b; });
    requestAnimationFrame(() => place(false)); if (typeof ro !== 'undefined' && ro) items.forEach(b => ro.observe(b));
  };
  el.addEventListener('click', e => { const b = e.target.closest('button'); if (!b || !el.contains(b)) return; if (b.dataset.v === String(cur)) return; cur = b.dataset.v; place(true); onPick(cur); });
  const ro = 'ResizeObserver' in window ? new ResizeObserver(() => place(false)) : null; if (ro) ro.observe(el);
  if (D.fonts && D.fonts.ready) D.fonts.ready.then(() => place(false));
  const so = setOptions; setOptions(opts); if (ro) items.forEach(b => ro.observe(b));
  return { el, set(v, anim = true) { if (String(v) === String(cur)) return; cur = v; place(anim); }, get value() { return cur; }, setOptions };
}

define('f-tabs', class extends FEl {
  static get observedAttributes() { return ['value']; }
  init() {
    this.tabs = this.__user.filter(n => n.nodeType === 1 && n.localName === 'f-tab');
    const opts = this.tabs.map((t, i) => ({ value: t.getAttribute('value') || t.getAttribute('label') || String(i), label: t.getAttribute('label') || t.getAttribute('value') || 'Tab ' + (i + 1), icon: t.getAttribute('icon') }));
    this._v = this._v ?? this.a('value') ?? (opts[0] && opts[0].value);
    this.ctl = segCtl(opts, this._v, v => { this._v = v; this.show(true); this.emit('change', v); });
    const bar = this.gen('div', 'f-tabbar'); bar.appendChild(this.ctl.el); this.prepend(bar);
    this.tabs.forEach((t, i) => t.dataset.v = opts[i].value);
  }
  show(anim) { (this.tabs || []).forEach(t => t.classList.toggle('on', t.dataset.v === String(this._v))); if (anim) haptic('tick'); }
  render() { const v = this.a('value'); if (v != null && this.__attrV !== v) { this.__attrV = v; this._v = v; } this.ctl && this.ctl.set(this._v, false); this.show(false); }
  get value() { return this._v; } set value(v) { this._v = v == null ? v : String(v); if (this.ctl) { this.ctl.set(this._v); this.show(false); } }
});
define('f-tab', class extends FEl {});

define('f-pager', class extends FEl {
  static get observedAttributes() { return ['index']; }
  init() {
    this.track = mk('div', 'f-pg-track'); this.track.setAttribute('fg', 'body'); this.track.append(...this.__user.filter(n => n.nodeType === 1)); this.appendChild(this.track);
    this.pages = [...this.track.children];
    if (!this.hasAttribute('nodots') && this.pages.length > 1) { this.dots = this.gen('div', 'f-dots', this.pages.map(() => '<i></i>').join('')); this.appendChild(this.dots); }
    this._i = this._i ?? this.n('index', 0);
    let t = 0; this.track.addEventListener('scroll', () => { this.paperTurn(); clearTimeout(t); t = setTimeout(() => { const i = Math.round(this.track.scrollLeft / Math.max(1, this.track.clientWidth)); if (i !== this._i) { this._i = i; this.marks(); haptic('tick'); this.emit('change', i); } }, 80); }, { passive: true });
    requestAnimationFrame(() => { this.track.scrollLeft = this._i * this.track.clientWidth; this.marks(); });
  }
  paperTurn() { if (R.dataset.theme !== 'paper' || reduced) return; const w = this.track.clientWidth; this.pages.forEach((p, i) => { const off = (p.offsetLeft - this.track.scrollLeft) / w; p.style.transform = Math.abs(off) < 1.2 ? `perspective(900px) rotateY(${clamp(-off * 18, -18, 18)}deg)` : ''; p.style.opacity = 1 - Math.min(0.5, Math.abs(off) * 0.5); }); }
  marks() { if (this.dots) [...this.dots.children].forEach((d, i) => d.classList.toggle('on', i === this._i)); }
  go(i) { this._i = clamp(i, 0, (this.pages || []).length - 1); if (this.track) this.track.scrollTo({ left: this._i * this.track.clientWidth, behavior: reduced ? 'auto' : 'smooth' }); this.marks(); }
  render() { const i = this.a('index'); if (i != null && +i !== this._i) this.go(+i); }
  get value() { return this._i; } set value(v) { this.go(num(v, 0)); }
});

define('f-accordion', class extends FEl {
  static get observedAttributes() { return ['title', 'open']; }
  init() {
    this.h = this.gen('button', 'f-acc-h'); this.h.type = 'button';
    const b = mk('div', 'f-acc-b'); b.setAttribute('fg', 'wrap'); const w = mk('div'); w.setAttribute('fg', 'wrap'); const inn = mk('div', 'f-acc-in'); inn.setAttribute('fg', 'body');
    inn.append(...this.__user); w.appendChild(inn); b.appendChild(w); this.append(this.h, b);
    this.h.addEventListener('click', () => { this.toggleAttribute('open'); this.emit('change', this.hasAttribute('open')); });
  }
  render() { this.h.innerHTML = `<span>${esc(this.a('title', ''))}</span>${icon('chevron-down')}`; this.h.setAttribute('aria-expanded', this.hasAttribute('open')); }
  get value() { return this.hasAttribute('open'); } set value(v) { this.toggleAttribute('open', !!v); }
});

define('f-sheet', class extends FEl {
  static get observedAttributes() { return ['open', 'title']; }
  init() { this.hidden = true; this.kids = this.__user; }
  render() { const o = flag(this, 'open'); if (o && !this.s) this.openSheet(); else if (!o && this.s) this.s.close(); }
  openSheet() {
    this.s = sheet({ title: this.a('title'), content: this.kids, onClose: () => { this.append(...this.kids); this.s = null; if (flag(this, 'open')) { this.removeAttribute('open'); } this.emit('change', false); this.emit('close'); } });
    this.emit('open');
  }
  open() { this.setAttribute('open', ''); } close() { this.removeAttribute('open'); }
  get value() { return flag(this, 'open'); } set value(v) { if (v) this.setAttribute('open', ''); else this.removeAttribute('open'); }
});

/* ---------------- surfaces & content ---------------- */
define('f-card', class extends FEl {
  static get observedAttributes() { return ['pad', 'href']; }
  init() { this.addEventListener('click', () => { const h = this.a('href'); if (h) Fitz.ui.open(h); }); }
  render() { const p = this.a('pad'); this.style.padding = p != null ? px(p) : ''; if (this.a('href')) this.setAttribute('pressable', ''); }
});

/** Animated number text: count-up on first show, rolls between values. */
function rollTo(node, to, o) {
  const f = v => fmt(v, o.format, o);
  const from = node.__v; node.__v = to;
  if (!isNum(to)) { node.textContent = to == null || to === '' ? '—' : String(to); return; }
  to = +to; cancelAnimationFrame(node.__raf); clearTimeout(node.__fin);
  const start = isNum(from) ? +from : (o.countUp === false ? to : 0);
  if (reduced || start === to || !visible) { node.textContent = f(to); return; }
  const ms = isNum(from) ? 600 : 900; const t0 = performance.now();
  const ease = t => 1 - Math.pow(2, -10 * t);
  const step = t => { const p = clamp((t - t0) / ms, 0, 1); node.textContent = f(lerp(start, to, p >= 1 ? 1 : ease(p))); if (p < 1) node.__raf = requestAnimationFrame(step); else node.textContent = f(to); };
  node.__raf = requestAnimationFrame(step);
  clearTimeout(node.__fin); node.__fin = setTimeout(() => { if (node.__v === to) { cancelAnimationFrame(node.__raf); node.textContent = f(to); } }, ms + 200);
}
const numOpts = el => ({ format: el.getAttribute('format') || 'number', currency: el.getAttribute('currency'), decimals: el.getAttribute('decimals'), prefix: el.getAttribute('prefix') || '', suffix: el.getAttribute('suffix') || '', signed: flag(el, 'signed'), countUp: el.getAttribute('count') !== 'false' });
function deltaHtml(d, f = 'percent', o = {}) {
  if (!isNum(d)) return d == null || d === '' ? '' : `<span class="f-delta f-flat">${esc(d)}</span>`;
  const t = +d > 0 ? 'f-up' : +d < 0 ? 'f-down' : 'f-flat';
  return `<span class="f-delta ${t}">${+d !== 0 ? icon(+d > 0 ? 'arrow-up' : 'arrow-down') : ''}${esc(fmt(Math.abs(+d), f, { ...o, signed: false }))}</span>`;
}

define('f-number', class extends FEl {
  static get observedAttributes() { return ['value', 'format', 'currency', 'decimals', 'prefix', 'suffix', 'tone']; }
  init() { if (this._v === undefined) { const v = this.a('value') ?? (this.__user.map(n => n.textContent).join('').trim() || null); this._v = isNum(v) ? +v : v; } this.textContent = ''; }
  render() { const v = this.a('value'); if (v != null && v !== this.__av) { this.__av = v; this._v = isNum(v) ? +v : v; } rollTo(this, this._v, numOpts(this)); if (this.getAttribute('tone') === 'auto') { this.classList.toggle('f-up', +this._v > 0); this.classList.toggle('f-down', +this._v < 0); } changed(this); }
  get value() { return this._v; } set value(v) { this._v = isNum(v) ? +v : v; if (this.__ready) this.update(); }
  _setText(v) { this.value = v; }
});

define('f-hero', class extends FEl {
  static get observedAttributes() { return ['label', 'value', 'format', 'currency', 'decimals', 'delta', 'delta-format', 'sub', 'prefix', 'suffix']; }
  init() { this.innerHTML = ''; this.l = this.gen('div', 'f-hero-l'); this.v = this.gen('div', 'f-hero-v'); this.d = this.gen('div', 'f-hero-d'); this.append(this.l, this.v, this.d); if (this._v === undefined) { const v = this.a('value'); this._v = isNum(v) ? +v : v; } }
  render() {
    const v = this.a('value'); if (v != null && v !== this.__av) { this.__av = v; this._v = isNum(v) ? +v : v; }
    const l = this.a('label'); this.l.textContent = l || ''; this.l.hidden = !l;
    rollTo(this.v, this._v, numOpts(this));
    const d = this.a('delta'), sub = this.a('sub');
    this.d.innerHTML = (d != null ? deltaHtml(d, this.a('delta-format', 'percent'), { currency: this.a('currency') }) : '') + (sub ? `<span class="f-dim" style="margin-left:8px;font-size:13px">${esc(sub)}</span>` : '');
    this.d.hidden = d == null && !sub;
  }
  get value() { return this._v; } set value(v) { this._v = isNum(v) ? +v : v; if (this.__ready) this.update(); }
});

function drawSpark(cv, vals, color, o = {}) {
  const w = cv.clientWidth || 64, hgt = cv.clientHeight || 26, dpr = devicePixelRatio || 1;
  cv.width = w * dpr; cv.height = hgt * dpr; const g = cv.getContext('2d'); g.scale(dpr, dpr); g.clearRect(0, 0, w, hgt);
  vals = vals.map(Number).filter(isFinite); if (vals.length < 2) return;
  const mn = Math.min(...vals), mx = Math.max(...vals), rg = mx - mn || 1;
  const P = vals.map((v, i) => [i / (vals.length - 1) * (w - 4) + 2, hgt - 3 - (v - mn) / rg * (hgt - 6)]);
  g.beginPath(); P.forEach(([x, y], i) => i ? g.lineTo(x, y) : g.moveTo(x, y));
  g.strokeStyle = color; g.lineWidth = o.width || 1.6; g.lineJoin = 'round'; g.lineCap = 'round'; g.stroke();
  if (o.fill !== false) { g.lineTo(P[P.length - 1][0], hgt); g.lineTo(P[0][0], hgt); g.closePath(); const gr = g.createLinearGradient(0, 0, 0, hgt); gr.addColorStop(0, color + '40'); gr.addColorStop(1, color + '00'); g.fillStyle = gr; g.fill(); }
}
const hex = c => { c = (c || '').trim(); if (/^#[0-9a-f]{6}$/i.test(c)) return c; if (/^#[0-9a-f]{3}$/i.test(c)) return '#' + [...c.slice(1)].map(x => x + x).join(''); const m = /rgba?\((\d+)[, ]+(\d+)[, ]+(\d+)/.exec(c); return m ? '#' + [m[1], m[2], m[3]].map(x => (+x).toString(16).padStart(2, '0')).join('') : '#FFC93C'; };
const parseSeries = v => { if (v == null) return []; if (Array.isArray(v)) return v; const s = String(v).trim(); if (s.startsWith('[')) { try { return JSON.parse(s); } catch (e) {} } return list(s).map(Number); };

define('f-stat', class extends FEl {
  static get observedAttributes() { return ['label', 'value', 'format', 'currency', 'decimals', 'delta', 'delta-format', 'spark', 'prefix', 'suffix', 'tone'] }
  init() { this.innerHTML = ''; this.l = this.gen('div', 'f-st-l'); this.row = this.gen('div', 'f-st-row'); this.v = mk('div', 'f-st-v'); this.cv = mk('canvas', 'f-spark'); this.d = this.gen('div', 'f-st-d'); this.row.append(this.v, this.cv); this.append(this.l, this.row, this.d); on('theme', () => this.update()); if (this._v === undefined) { const v = this.a('value'); this._v = isNum(v) ? +v : v; } }
  render() {
    const v = this.a('value'); if (v != null && v !== this.__av) { this.__av = v; this._v = isNum(v) ? +v : v; }
    this.l.textContent = this.a('label', ''); rollTo(this.v, this._v, numOpts(this));
    const d = this.a('delta'); this.d.innerHTML = d != null ? deltaHtml(d, this.a('delta-format', 'percent')) : ''; this.d.hidden = d == null;
    const sp = parseSeries(this._spark ?? this.a('spark')); this.cv.hidden = sp.length < 2;
    if (sp.length > 1) { const tone = this.a('tone') || (sp[sp.length - 1] >= sp[0] ? 'ok' : 'bad'); requestAnimationFrame(() => drawSpark(this.cv, sp, hex(cssVar('--f-' + (tone === 'dim' ? 'dim' : tone)) || cssVar('--f-accent')))); }
  }
  get value() { return this._v; } set value(v) { this._v = isNum(v) ? +v : v; if (this.__ready) this.update(); }
  set spark(v) { this._spark = v; this.update(); }
});

define('f-item', class extends FEl {
  static get observedAttributes() { return ['leading', 'icon', 'avatar', 'img', 'title', 'sub', 'trailing', 'trailing-sub', 'trailing-tone', 'tone', 'chevron', 'href', 'swipe', 'format', 'currency'] }
  init() {
    this.slots = {}; this.extra = [];
    for (const n of this.__user) { if (n.nodeType === 1 && n.getAttribute('slot')) this.slots[n.getAttribute('slot')] = n; else if (n.nodeType === 1 || (n.nodeType === 3 && n.data.trim())) this.extra.push(n); }
    this.row = this.gen('div', 'f-it'); this.row.setAttribute('fg', 'wrap'); this.appendChild(this.row);
    this.addEventListener('click', e => { if (this.__swiped) { e.stopPropagation(); return; } const h = this.a('href'); if (h && !e.target.closest('.f-it-acts')) Fitz.ui.open(h); });
  }
  render() {
    const lead = this.a('leading'), ic = this.a('icon'), av = this.a('avatar'), im = this.a('img');
    let leadHtml = '';
    if (ic) leadHtml = `<div fg class="f-it-lead"${this.a('tone') ? ` style="color:var(--f-${esc(this.a('tone'))})"` : ''}><f-icon name="${esc(ic)}"></f-icon></div>`;
    else if (av != null) leadHtml = `<f-avatar fg name="${esc(av)}"${im ? ` src="${esc(im)}"` : ''}></f-avatar>`;
    else if (im) leadHtml = `<div fg class="f-it-lead"><f-img src="${esc(im)}" style="width:100%;height:100%"></f-img></div>`;
    else if (lead) leadHtml = `<div fg class="f-it-lead">${esc(lead)}</div>`;
    const tr = this.a('trailing'), ts = this.a('trailing-sub'); const fm = this.a('format');
    const ttone = this.a('trailing-tone') || (ts && /^[+\-−]/.test(ts) ? (/^[+]/.test(ts) ? 'ok' : 'bad') : null);
    const trv = tr != null && fm && isNum(tr) ? fmt(tr, fm, { currency: this.a('currency') }) : tr;
    this.row.innerHTML = `${leadHtml}<div class="f-it-main" fg="wrap"><div fg class="f-it-t">${esc(this.a('title', ''))}</div>${this.a('sub') ? `<div fg class="f-it-s">${esc(this.a('sub'))}</div>` : ''}</div>${tr != null || ts != null ? `<div fg class="f-it-tr">${tr != null ? `<div class="f-it-tv">${esc(trv)}</div>` : ''}${ts != null ? `<div class="f-it-ts"${ttone ? ` tone="${esc(ttone)}"` : ''}>${esc(ts)}</div>` : ''}</div>` : ''}${flag(this, 'chevron') || this.a('href') ? `<span fg class="f-chev">${icon('chevron-right', 'f-ic')}</span>` : ''}`;
    const tv = this.row.querySelector('.f-it-ts[tone]'); if (tv) tv.style.color = `var(--f-${ttone})`;
    const ch = this.row.querySelector('.f-chev svg'); if (ch) { ch.style.width = '18px'; ch.style.height = '18px'; }
    if (this.slots.leading) this.row.prepend(this.slots.leading);
    if (this.slots.trailing) this.row.appendChild(this.slots.trailing);
    if (this.slots.sub) this.row.querySelector('.f-it-main').appendChild(this.slots.sub);
    if (this.extra.length) this.row.querySelector('.f-it-main').append(...this.extra);
    if (this.a('href')) this.setAttribute('pressable', '');
    this.setupSwipe();
  }
  setupSwipe() {
    const acts = parseOptions(this.a('swipe'));
    if (this.acts) { this.acts.remove(); this.acts = null; }
    if (!acts.length) { this.__g && this.__g(); this.__g = null; return; }
    this.acts = this.gen('div', 'f-it-acts', acts.map(x => { const t = /^(bad|ok|warn|accent)$/.test(x.label) ? x.label : ''; return `<button data-a="${esc(x.value)}" data-tone="${esc(t)}">${esc(x.value)}</button>`; }).join(''));
    this.prepend(this.acts);
    if (this.__g) return;
    let open = 0;
    const W = () => this.acts ? this.acts.offsetWidth : 0;
    const set = (x, anim) => { const r = this.row; const fromX = parseFloat(r.style.translate) || 0; r.style.translate = x + 'px 0'; if (anim) animate(r, { x: [fromX, x] }, { preset: 'bounce' }); };
    this.__g = gesture(this.row, {
      drag: (dx, dy, ph) => { if (!this.acts) return; if (ph === 'start') { this.row.style.transition = 'none'; return; } const base = open ? -W() : 0; if (ph === 'move') { if (Math.abs(dx) > Math.abs(dy)) { this.__swiped = true; set(clamp(base + dx, -W() * 1.25, 0)); } } else { const x = base + dx; open = x < -W() / 2 && ph === 'end' ? 1 : 0; set(open ? -W() : 0, true); setTimeout(() => { this.__swiped = false; }, 50); } },
    });
    this.acts.addEventListener('click', e => { const b = e.target.closest('button'); if (!b) return; e.stopPropagation(); open = 0; set(0, true); haptic('confirm'); this.emit('swipe', { action: b.dataset.a }); });
  }
});

define('f-table', class extends FEl {
  static get observedAttributes() { return ['data', 'columns', 'sortable', 'sticky', 'height', 'limit'] }
  init() { this.sortK = null; this.desc = false; this.addEventListener('click', e => { const th = e.target.closest('th[data-sort]'); if (!th) return; const k = th.dataset.sort; if (this.sortK === k) this.desc = !this.desc; else { this.sortK = k; this.desc = true; } haptic('tick'); flip(() => this.draw(), this); }); }
  render() {
    const d = this.a('data'); if (this.eff) { this.eff.dispose(); this.eff = null; }
    if (d && !/^\s*\[/.test(d) && this._rows === undefined) { this.eff = effect(() => { const v = evalExpr(d, this.__bound || EMPTY); this.rows = v ? clone(unwrap(v)) : []; this.draw(); }, this); return; }
    this.rows = this._rows ?? (d ? (() => { try { return JSON.parse(d); } catch (e) { return []; } })() : []); this.draw();
  }
  draw() {
    let rows = Array.isArray(this.rows) ? [...this.rows] : [];
    let cols = (this.a('columns') ? list(this.a('columns')) : Object.keys(rows[0] || {})).map(c => { const [key, label, f] = c.split(':'); return { key, label: label || key, f: f || '' }; });
    const isN = c => ['num', 'number', 'currency', 'percent', 'compact', 'delta', 'int'].includes(c.f) || (!c.f && rows.length && rows.every(r => isNum(r[c.key])));
    if (this.sortK) { const k = this.sortK; rows.sort((a, b) => { const x = a[k], y = b[k]; const r = isNum(x) && isNum(y) ? x - y : String(x).localeCompare(String(y)); return this.desc ? -r : r; }); }
    const lim = this.n('limit', 0); if (lim) rows = rows.slice(0, lim);
    const sortable = this.hasAttribute('sortable');
    const cell = (c, v) => { if (c.f === 'delta') return `<span class="${toneOf(v) === 'ok' ? 'f-up' : toneOf(v) === 'bad' ? 'f-down' : ''}">${esc(fmt(v, 'percent', { signed: true }))}</span>`; if (isN(c) && isNum(v)) return esc(fmt(v, c.f === 'num' || !c.f ? 'number' : c.f)); return esc(v ?? ''); };
    if (this.a('height')) this.style.setProperty('--f-table-h', px(this.a('height')));
    this.innerHTML = `<table><thead><tr>${cols.map(c => `<th${sortable ? ` data-sort="${esc(c.key)}"` : ''} class="${isN(c) ? 'n' : ''}${this.sortK === c.key ? ' on' + (this.desc ? ' desc' : '') : ''}">${esc(c.label)}${this.sortK === c.key ? '<span class="f-arrow">▴</span>' : ''}</th>`).join('')}</tr></thead><tbody>${rows.map(r => `<tr>${cols.map(c => `<td class="${isN(c) ? 'n' : ''}">${cell(c, r[c.key])}</td>`).join('')}</tr>`).join('')}</tbody></table>`;
  }
  set data(v) { this._rows = v; this.update(); } get data() { return this.rows; }
});

define('f-kv', class extends FEl {
  static get observedAttributes() { return ['label', 'value', 'format', 'currency', 'decimals'] }
  render() { const v = this._v ?? this.a('value'); const f = this.a('format'); this.innerHTML = `<span class="f-kv-k">${esc(this.a('label', ''))}</span><span class="f-kv-v">${esc(f && isNum(v) ? fmt(v, f, numOpts(this)) : v ?? '—')}</span>`; }
  set value(v) { this._v = v; this.update(); } get value() { return this._v ?? this.a('value'); }
});
define('f-chip', class extends FEl {
  static get observedAttributes() { return ['icon', 'selected', 'label'] }
  init() { this.lbl = this.__user; this.setAttribute('role', 'button'); this.addEventListener('click', () => { if (this.hasAttribute('toggle')) { this.toggleAttribute('selected'); this.emit('change', this.hasAttribute('selected')); } }); }
  render() { [...this.querySelectorAll(':scope > [fg]')].forEach(n => n.remove()); const ic = this.a('icon'); if (ic) { const i = this.gen('f-icon'); i.setAttribute('name', ic); this.prepend(i); } if (this.a('label') && !this.lbl.length) { this.lbl = [D.createTextNode(this.a('label'))]; this.append(...this.lbl); } this.setAttribute('aria-pressed', this.hasAttribute('selected')); }
  _bindGet() { return this.hasAttribute('selected'); } _bindSet(v) { this.toggleAttribute('selected', !!v); }
});
define('f-badge', class extends FEl { static get observedAttributes() { return ['label'] } render() { const l = this.a('label'); if (l != null) this.textContent = l; } });
const AV_COLORS = ['#D4A933', '#2C3A66', '#17B890', '#B88A1E', '#FF5C8A', '#3D4D80', '#0FA877', '#C75A00'];
define('f-avatar', class extends FEl {
  static get observedAttributes() { return ['name', 'src', 'size'] }
  render() { const n = this.a('name', '?'), src = this.a('src'), sz = this.a('size'); if (sz) this.style.setProperty('--s', px(sz)); this.style.setProperty('--f-av', AV_COLORS[hash(n) % AV_COLORS.length]); const ini = n.split(/\s+/).filter(Boolean).slice(0, 2).map(w => [...w][0]).join('').toUpperCase(); this.innerHTML = src ? `<img alt="" src="${esc(proxied(src))}">` : esc(ini); const im = this.querySelector('img'); if (im) im.onerror = () => { this.textContent = ini; }; }
});
define('f-icon', class extends FEl {
  static get observedAttributes() { return ['name', 'size'] }
  render() { const s = this.a('size'); if (s) { this.style.width = px(s); this.style.height = px(s); } this.innerHTML = icon(this.a('name', 'dot')); }
});
function proxied(src) { if (!src) return ''; if (/^(data:|blob:)/.test(src)) return src; if (/^https?:\/\//i.test(src)) return N ? '/proxy?u=' + encodeURIComponent(src) : src; return src; }
define('f-img', class extends FEl {
  static get observedAttributes() { return ['src', 'alt', 'ratio', 'fit', 'radius'] }
  render() {
    const r = this.a('ratio'); if (r) this.style.setProperty('--ratio', r.replace(':', '/')); const f = this.a('fit'); if (f) this.style.setProperty('--fit', f); const rd = this.a('radius'); if (rd) this.style.borderRadius = px(rd);
    const src = this.a('src'); if (src === this.__src) return; this.__src = src;
    this.innerHTML = ''; if (!src) return;
    const im = new Image(); im.alt = this.a('alt', ''); im.decoding = 'async'; im.onload = () => im.classList.add('on'); im.onerror = () => { this.innerHTML = `<div style="position:absolute;inset:0;display:grid;place-items:center;color:var(--f-mute)">${icon('eye')}</div>`; const s = this.querySelector('svg'); if (s) { s.style.width = '22px'; s.style.height = '22px'; } };
    im.src = proxied(src); this.appendChild(im);
  }
});
const TONE_ICON = { bad: 'alert', warn: 'alert', ok: 'check-circle', accent: 'info', dim: 'info' };
define('f-banner', class extends FEl {
  static get observedAttributes() { return ['tone', 'title', 'text', 'action', 'icon'] }
  init() { this.addEventListener('click', e => { if (e.target.closest('.f-bn-a')) this.emit('action'); }); }
  render() {
    [...this.querySelectorAll(':scope > [fg]')].forEach(n => n.remove());
    const t = this.a('tone', 'accent'); const ic = this.gen('f-icon'); ic.setAttribute('name', this.a('icon') || TONE_ICON[t] || 'info');
    const m = this.gen('div', 'f-bn-m', `${this.a('title') ? `<div class="f-bn-t">${esc(this.a('title'))}</div>` : ''}${this.a('text') ? `<div class="f-bn-s">${esc(this.a('text'))}</div>` : ''}`);
    m.setAttribute('fg', 'body'); m.append(...this.__user);
    this.append(ic, m);
    if (this.a('action')) { const b = this.gen('f-button', 'f-bn-a'); b.setAttribute('size', 's'); b.setAttribute('variant', 'soft'); b.textContent = this.a('action'); this.append(b); }
  }
});
define('f-news', class extends FEl {
  static get observedAttributes() { return ['headline', 'title', 'source', 'age', 'time', 'url', 'image', 'symbol', 'query', 'limit'] }
  init() { this.addEventListener('click', e => { const it = e.target.closest('[data-url]'); const u = it ? it.dataset.url : this.a('url'); if (u) Fitz.ui.open(u); }); on('refreshed', () => { if (this.feed) this.load(); }); }
  render() {
    const sym = this.a('symbol'), q = this.a('query');
    if (sym || q) { this.feed = true; this.style.display = 'block'; this.style.cursor = 'default'; this.style.borderBottom = '0'; this.style.padding = '0'; if (this.__fk !== (sym || '') + (q || '')) { this.__fk = (sym || '') + (q || ''); this.load(); } return; }
    const im = this.a('image');
    this.innerHTML = `<div class="f-nw-m"><div class="f-nw-h">${esc(this.a('headline') || this.a('title') || '')}</div><div class="f-nw-s">${esc([this.a('source'), ago(this.a('age') ?? this.a('time'))].filter(Boolean).join(' · '))}</div></div>${im ? `<f-img src="${esc(im)}"></f-img>` : ''}`;
  }
  async load() {
    const sym = this.a('symbol'), q = this.a('query'), lim = this.n('limit', 5);
    const key = '_film.news.' + (sym || q);
    const cached = Fitz.state.peek(key);
    const draw = items => { this.innerHTML = items.length ? items.map(n => `<f-news headline="${esc(n.title)}" source="${esc(n.source || '')}" age="${esc(n.publishedAt || '')}" url="${esc(n.url || '')}"></f-news>`).join('') : `<f-empty icon="news" title="No recent news"></f-empty>`; };
    if (cached) draw(cached); else this.innerHTML = '<f-skeleton kind="list" lines="3"></f-skeleton>';
    try { const items = (sym ? await Fitz.news.forSymbol(sym, { limit: lim }) : await Fitz.news.search(q, { limit: lim })) || []; const trimmed = items.slice(0, lim).map(n => ({ title: n.title, source: n.source, publishedAt: n.publishedAt, url: n.url })); if (JSON.stringify(trimmed) !== JSON.stringify(cached)) { draw(trimmed); Fitz.state.set(key, trimmed).catch(() => {}); } }
    catch (e) { if (!cached) this.innerHTML = `<f-banner tone="bad" title="Couldn't load news" action="Retry"></f-banner>`; const b = this.querySelector('f-banner'); if (b) b.addEventListener('action', () => this.load()); }
  }
});
function md(src) {
  const inline = s => esc(s).replace(/`([^`]+)`/g, '<code>$1</code>').replace(/\*\*([^*]+)\*\*/g, '<b>$1</b>').replace(/(^|[^*])\*([^*\n]+)\*/g, '$1<i>$2</i>').replace(/_([^_\n]+)_/g, '<i>$1</i>').replace(/\[([^\]]+)\]\((https?:[^)\s]+)\)/g, '<a href="$2">$1</a>');
  const lines = String(src || '').replace(/\r/g, '').split('\n'); let out = '', i = 0;
  while (i < lines.length) {
    const l = lines[i];
    if (/^```/.test(l)) { let code = ''; i++; while (i < lines.length && !/^```/.test(lines[i])) code += lines[i++] + '\n'; i++; out += `<pre><code>${esc(code)}</code></pre>`; continue; }
    let m;
    if ((m = /^(#{1,3})\s+(.*)/.exec(l))) { out += `<h${m[1].length}>${inline(m[2])}</h${m[1].length}>`; i++; continue; }
    if (/^\s*([-*+]|\d+\.)\s+/.test(l)) { const ol = /^\s*\d+\./.test(l); let items = ''; while (i < lines.length && /^\s*([-*+]|\d+\.)\s+/.test(lines[i])) items += `<li>${inline(lines[i++].replace(/^\s*([-*+]|\d+\.)\s+/, ''))}</li>`; out += ol ? `<ol>${items}</ol>` : `<ul>${items}</ul>`; continue; }
    if (/^>\s?/.test(l)) { let q = ''; while (i < lines.length && /^>\s?/.test(lines[i])) q += lines[i++].replace(/^>\s?/, '') + ' '; out += `<blockquote>${inline(q)}</blockquote>`; continue; }
    if (/^(-{3,}|\*{3,})\s*$/.test(l)) { out += '<hr>'; i++; continue; }
    if (!l.trim()) { i++; continue; }
    let p = ''; while (i < lines.length && lines[i].trim() && !/^(#{1,3}\s|```|>\s?|\s*([-*+]|\d+\.)\s+)/.test(lines[i])) p += lines[i++] + ' ';
    out += `<p>${inline(p.trim())}</p>`;
  }
  return out;
}
const dedent = s => { const ls = String(s).replace(/^\n+|\s+$/g, '').split('\n'); const ind = Math.min(...ls.filter(l => l.trim()).map(l => l.match(/^\s*/)[0].length)); return ls.map(l => l.slice(isFinite(ind) ? ind : 0)).join('\n'); };
define('f-md', class extends FEl {
  static get observedAttributes() { return ['src'] }
  init() { if (this._src === undefined) this._src = dedent(this.__user.map(n => n.textContent).join('')); }
  render() { const s = this.a('src'); this.innerHTML = md(s != null ? s : this._src); changed(this); }
  _setText(v, s) { this._src = s; if (this.__ready) this.update(); }
  get value() { return this._src; } set value(v) { this._setText(v, v == null ? '' : String(v)); }
});
function highlight(code) {
  return esc(code).replace(/(\/\/[^\n]*|#[^\n]*$|\/\*[\s\S]*?\*\/)|(&quot;(?:[^&]|&(?!quot;))*?&quot;|&#39;(?:[^&]|&(?!#39;))*?&#39;|`[^`]*`)|\b(const|let|var|function|return|if|else|for|while|async|await|import|from|def|class|new|true|false|null|None|True|False|in|of)\b|\b(\d+(?:\.\d+)?)\b/gm, (m, c, s, k, n) => c ? `<span class="c">${c}</span>` : s ? `<span class="s">${s}</span>` : k ? `<span class="k">${k}</span>` : `<span class="n">${n}</span>`);
}
define('f-code', class extends FEl {
  init() { if (this._src === undefined) this._src = dedent(this.__user.map(n => n.textContent).join('')); }
  render() { this.innerHTML = `<pre><code>${highlight(this._src)}</code></pre><f-icon-button class="f-copy" icon="copy" variant="ghost" label="Copy"></f-icon-button>`; this.querySelector('.f-copy').addEventListener('click', () => Fitz.ui.copy(this._src)); }
  _setText(v, s) { this._src = s; if (this.__ready) this.update(); }
  get value() { return this._src; } set value(v) { this._setText(v, String(v ?? '')); }
});
define('f-ticker', class extends FEl {
  static get observedAttributes() { return ['items', 'symbols', 'speed'] }
  init() { on('refreshed', () => { if (this.a('symbols')) this.load(); }); }
  render() { const s = this.a('symbols'); if (s) { if (s !== this.__s) { this.__s = s; this.items = (Fitz.state.peek('_film.tk.' + s) || list(s).map(x => ({ symbol: x }))); this.draw(); this.load(); } return; } this.items = parseOptions(this._items ?? this.a('items')).map(o => ({ symbol: o.value, changePct: isNum(o.label) ? +o.label : null, text: isNum(o.label) || o.label === o.value ? null : o.label })); this.draw(); }
  async load() { try { const q = await Fitz.stocks.quote(list(this.a('symbols'))); this.items = q.map(x => ({ symbol: x.symbol, price: x.price, changePct: x.changePct })); Fitz.state.set('_film.tk.' + this.a('symbols'), this.items).catch(() => {}); this.draw(); } catch (e) {} }
  draw() {
    const one = (this.items || []).map(i => `<span class="f-tk-i"><b>${esc(i.symbol)}</b>${i.price != null ? `<span>${esc(fmt(i.price, 'number', { decimals: 2 }))}</span>` : ''}${i.changePct != null ? `<span class="${i.changePct >= 0 ? 'f-up' : 'f-down'}">${esc(fmt(i.changePct, 'percent', { signed: true }))}</span>` : ''}${i.text ? `<span class="f-dim">${esc(i.text)}</span>` : ''}</span>`).join('');
    this.innerHTML = `<div class="f-tk-track">${one}${one}</div>`;
    requestAnimationFrame(() => { const w = this.firstChild.scrollWidth / 2; this.style.setProperty('--f-tk-dur', Math.max(8, w / (this.n('speed', 40))) + 's'); });
  }
  set value(v) { this._items = v; this.update(); }
});
define('f-empty', class extends FEl {
  static get observedAttributes() { return ['title', 'sub', 'action', 'icon'] }
  init() { this.addEventListener('click', e => { if (e.target.closest('.f-em-a')) this.emit('action'); }); }
  render() { const ic = this.a('icon'); this.innerHTML = `${ic ? `<f-icon name="${esc(ic)}" style="width:32px;height:32px;color:var(--f-mute);margin-bottom:8px"></f-icon>` : BOW_SVG}<div class="f-em-t">${esc(this.a('title', 'Nothing here yet'))}</div>${this.a('sub') ? `<div class="f-em-s">${esc(this.a('sub'))}</div>` : ''}${this.a('action') ? `<f-button class="f-em-a" variant="soft" size="s">${esc(this.a('action'))}</f-button>` : ''}`; const p = this.querySelector('.f-arch path'); if (p) drawAnim(p, 0); }
});
define('f-skeleton', class extends FEl {
  static get observedAttributes() { return ['lines', 'kind', 'height'] }
  render() {
    const k = this.a('kind', 'text'), n = this.n('lines', 3), h = this.a('height');
    if (k === 'chart' || k === 'card' || k === 'block') this.innerHTML = `<i class="f-blk" style="height:${px(h || (k === 'chart' ? 200 : 96))}"></i>`;
    else if (k === 'list') this.innerHTML = Array.from({ length: n }, () => `<div style="display:flex;gap:12px;align-items:center"><i class="f-blk" style="width:36px;height:36px;border-radius:12px"></i><div style="flex:1;display:flex;flex-direction:column;gap:6px"><i style="width:60%"></i><i style="width:35%;height:10px"></i></div></div>`).join('');
    else if (k === 'hero') this.innerHTML = `<i style="width:30%;height:12px"></i><i style="width:65%;height:40px;border-radius:12px"></i>`;
    else this.innerHTML = Array.from({ length: n }, (_, i) => `<i style="width:${i === n - 1 ? 55 : 92 - (i % 3) * 8}%"></i>`).join('');
  }
});

/* ---------------- inputs ---------------- */
define('f-button', class extends FEl {
  static get observedAttributes() { return ['icon', 'loading', 'disabled', 'label'] }
  init() { this.setAttribute('role', 'button'); if (!this.hasAttribute('tabindex')) this.tabIndex = 0; this.addEventListener('keydown', e => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); this.click(); } }); if (this.a('label') && !this.__user.length) this.append(D.createTextNode(this.a('label'))); }
  render() {
    [...this.querySelectorAll(':scope > [fg]')].forEach(n => n.remove());
    const ic = this.a('icon'); if (ic) { const i = this.gen('f-icon'); i.setAttribute('name', ic); this.prepend(i); }
    if (flag(this, 'loading')) { const s = this.gen('span', '', SPIN_SVG); s.className = 'f-spin-w'; s.firstChild.style.cssText = 'position:absolute;inset:0;margin:auto;width:28px;height:20px'; this.append(s); }
    this.setAttribute('aria-busy', flag(this, 'loading')); this.setAttribute('aria-disabled', flag(this, 'disabled'));
  }
  set loading(v) { this.toggleAttribute('loading', !!v); } get loading() { return flag(this, 'loading'); }
});
define('f-icon-button', class extends FEl {
  static get observedAttributes() { return ['icon', 'label'] }
  init() { this.setAttribute('role', 'button'); if (!this.hasAttribute('tabindex')) this.tabIndex = 0; }
  render() { this.innerHTML = `<f-icon name="${esc(this.a('icon', 'dot'))}"></f-icon>`; this.setAttribute('aria-label', this.a('label') || this.a('icon') || ''); }
});
class FSeg extends FEl {
  static get observedAttributes() { return ['options', 'value'] }
  defaults() { return ''; }
  init() {
    const opts = this.a('options') ?? this.defaults();
    if (this._v == null) this._v = this.a('value') ?? (parseOptions(opts)[0] || {}).value;
    this.ctl = segCtl(opts, this._v, v => { this._v = v; this.emit('input', v); this.emit('change', v); changed(this); }, { small: this.hasAttribute('small') || this.localName === 'f-range', icons: this.localName === 'f-chart-type' || this.hasAttribute('icons'), labels: this.hasAttribute('labels') });
    this.ctl.el.setAttribute('fg', ''); this.appendChild(this.ctl.el); this.__opts = opts;
  }
  render() { const o = this.a('options') ?? this.defaults(); if (o !== this.__opts) { this.__opts = o; this.ctl.setOptions(o); } const v = this.a('value'); if (v != null && v !== this.__av) { this.__av = v; this._v = v; } this.ctl.set(this._v, false); }
  get value() { return this._v; } set value(v) { this._v = v == null ? v : String(v); if (this.ctl) this.ctl.set(this._v); }
}
define('f-segmented', class extends FSeg {});
define('f-range', class extends FSeg { defaults() { return '1D,1W,1M,3M,1Y,5Y'; } });
define('f-chart-type', class extends FSeg { defaults() { return 'line,area,candle'; } });

function gummy(el, dir) { if (reduced || !el) return; el.animate([{ scale: '1 1' }, { scale: (dir ? '1.3 0.92' : '0.92 1.3'), offset: 0.3 }, { scale: '1 1' }], { duration: SPRINGS.jelly.ms * 0.8, easing: 'ease-out' }); }
class FCheckable extends FEl {
  static get observedAttributes() { return ['checked', 'label', 'sub', 'disabled'] }
  init() { this.setAttribute('role', this.localName === 'f-toggle' ? 'switch' : this.localName === 'f-radio' ? 'radio' : 'checkbox'); this.tabIndex = 0; this.extra = this.__user; this.addEventListener('click', () => this.flipIt()); this.addEventListener('keydown', e => { if (e.key === ' ' || e.key === 'Enter') { e.preventDefault(); this.flipIt(); } }); }
  flipIt() {
    if (flag(this, 'disabled')) return;
    if (this.localName === 'f-radio') { if (this.hasAttribute('checked')) return; const nm = this.a('name'); if (nm) D.querySelectorAll(`f-radio[name="${CSS.escape(nm)}"]`).forEach(r => r !== this && r.removeAttribute('checked')); this.setAttribute('checked', ''); }
    else this.toggleAttribute('checked');
    gummy(this.querySelector('.f-sw > i, .f-box'), true);
    this.emit('input', this._bindGet()); this.emit('change', this._bindGet()); changed(this);
  }
  render() {
    const box = this.localName === 'f-toggle' ? '<span class="f-sw" fg><i></i></span>' : `<span class="f-box" fg>${this.localName === 'f-check' ? '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg>' : ''}</span>`;
    const lbl = this.a('label'), sub = this.a('sub');
    [...this.querySelectorAll(':scope > [fg]')].forEach(n => n.remove());
    const l = this.gen('span', 'f-lbl', `${lbl ? esc(lbl) : ''}${sub ? `<span class="f-sub">${esc(sub)}</span>` : ''}`); l.setAttribute('fg', 'body'); l.append(...this.extra);
    if (this.localName === 'f-toggle') { this.append(l); this.insertAdjacentHTML('beforeend', box); } else { this.insertAdjacentHTML('beforeend', box); this.append(l); }
    this.setAttribute('aria-checked', this.hasAttribute('checked'));
  }
  _bindGet() { return this.localName === 'f-radio' ? (this.hasAttribute('checked') ? this.a('value') : undefined) : this.hasAttribute('checked'); }
  _bindSet(v) { this.toggleAttribute('checked', this.localName === 'f-radio' ? String(v) === String(this.a('value')) : !!v); }
  get value() { return this.localName === 'f-radio' ? this.a('value') : this.hasAttribute('checked'); }
  set value(v) { this._bindSet(v); }
  get checked() { return this.hasAttribute('checked'); } set checked(v) { this.toggleAttribute('checked', !!v); }
}
define('f-toggle', class extends FCheckable {});
define('f-check', class extends FCheckable {});
define('f-radio', class extends FCheckable {
  _bindGet() { return this.hasAttribute('checked') ? this.a('value') : undefined; }
});

define('f-slider', class extends FEl {
  static get observedAttributes() { return ['min', 'max', 'step', 'value', 'label', 'format', 'suffix'] }
  init() {
    this.innerHTML = ''; this.h = this.gen('div', 'f-sl-h'); this.s = this.gen('div', 'f-sl', '<div class="f-sl-t"></div><div class="f-sl-f"></div><div class="f-sl-k"></div>'); this.append(this.h, this.s);
    this.setAttribute('role', 'slider'); this.tabIndex = 0;
    if (this._v == null) this._v = this.n('value', this.n('min', 0));
    const pick = (e, end) => { const r = this.s.getBoundingClientRect(); const p = clamp((e.clientX - r.left - 12) / (r.width - 24), 0, 1); this.set(this.n('min', 0) + p * (this.n('max', 100) - this.n('min', 0)), end); };
    this.s.addEventListener('pointerdown', e => { this.s.setPointerCapture(e.pointerId); this.drag = { x: e.clientX, y: e.clientY, on: false }; });
    this.s.addEventListener('pointermove', e => { if (!this.drag) return; if (!this.drag.on && Math.abs(e.clientX - this.drag.x) > 4) { this.drag.on = true; this.classList.add('f-drag'); } if (this.drag.on) pick(e); });
    const up = e => { if (!this.drag) return; const was = this.drag.on; this.drag = null; this.classList.remove('f-drag'); if (e.type === 'pointerup') pick(e, true); else if (was) this.emit('change', this._v); };
    this.s.addEventListener('pointerup', up); this.s.addEventListener('pointercancel', up);
    this.addEventListener('keydown', e => { const st = this.n('step', 1); if (e.key === 'ArrowRight' || e.key === 'ArrowUp') this.set(this._v + st, true); if (e.key === 'ArrowLeft' || e.key === 'ArrowDown') this.set(this._v - st, true); });
  }
  set(v, end) {
    const mn = this.n('min', 0), mx = this.n('max', 100), st = this.n('step', 1);
    v = clamp(Math.round((v - mn) / st) * st + mn, mn, mx); v = +v.toFixed(6);
    const ch = v !== this._v; this._v = v; this.paint();
    if (ch) { if ((mx - mn) / st <= 100) haptic('tick'); this.emit('input', v); }
    if (end) this.emit('change', v);
  }
  paint() { const mn = this.n('min', 0), mx = this.n('max', 100); this.style.setProperty('--p', (this._v - mn) / ((mx - mn) || 1)); const l = this.a('label'); this.h.innerHTML = l || this.hasAttribute('format') ? `<span>${esc(l || '')}</span><b>${esc(fmt(this._v, this.a('format', 'number'), { suffix: this.a('suffix') || '', currency: this.a('currency') }))}</b>` : ''; this.h.hidden = !this.h.innerHTML; this.setAttribute('aria-valuenow', this._v); }
  render() { const v = this.a('value'); if (v != null && v !== this.__av) { this.__av = v; this._v = num(v); } this.paint(); }
  get value() { return this._v; } set value(v) { this._v = num(v, this._v); if (this.__ready) this.paint(); }
});
define('f-stepper', class extends FEl {
  static get observedAttributes() { return ['min', 'max', 'step', 'value', 'format'] }
  init() {
    this.innerHTML = '<button type="button" fg aria-label="Decrease">−</button><span class="f-stp-v" fg></span><button type="button" fg aria-label="Increase">+</button>';
    if (this._v == null) this._v = this.n('value', this.n('min', 0));
    const [m, , p] = this.children;
    m.addEventListener('click', () => this.step(-1)); p.addEventListener('click', () => this.step(1));
  }
  step(d) { const st = this.n('step', 1); const mn = this.a('min') != null ? this.n('min') : -Infinity, mx = this.a('max') != null ? this.n('max') : Infinity; const v = clamp(+(this._v + d * st).toFixed(6), mn, mx); if (v === this._v) { shake(this); return; } this._v = v; this.paint(d); this.emit('input', v); this.emit('change', v); }
  paint(d) { const el = this.children[1]; el.textContent = fmt(this._v, this.a('format', 'number')); if (d && !reduced) animate(el, { y: [d * -10, 0], opacity: [0.2, 1] }, { preset: 'snap', keep: false }); this.children[0].disabled = this.a('min') != null && this._v <= this.n('min'); this.children[2].disabled = this.a('max') != null && this._v >= this.n('max'); }
  render() { const v = this.a('value'); if (v != null && v !== this.__av) { this.__av = v; this._v = num(v); } this.paint(); }
  get value() { return this._v; } set value(v) { this._v = num(v, 0); if (this.__ready) this.paint(); }
});

class FText extends FEl {
  static get observedAttributes() { return ['label', 'placeholder', 'type', 'value', 'error', 'rows', 'inputmode', 'maxlength'] }
  init() {
    const area = this.localName === 'f-textarea';
    this.innerHTML = `<label class="f-field-l" fg hidden></label><div class="f-field" fg>${this.localName === 'f-search' ? icon('search') : ''}${area ? '<textarea rows="3"></textarea>' : '<input>'}${this.localName === 'f-search' ? `<f-icon-button icon="x" variant="ghost" label="Clear" hidden style="width:32px;min-height:32px;margin-right:-8px"></f-icon-button>` : ''}</div><div class="f-err" fg hidden></div>`;
    this.inp = this.querySelector('input,textarea'); this.lab = this.firstElementChild; this.err = this.lastElementChild; this.clr = this.querySelector('f-icon-button');
    if (this._v == null) this._v = this.a('value') ?? '';
    this.inp.value = this._v;
    let deb = 0;
    this.inp.addEventListener('input', e => { e.stopPropagation(); this._v = this.inp.value; if (area) this.fit(); if (this.clr) this.clr.hidden = !this._v; this.emit('input', this._v); if (this.localName === 'f-search') { clearTimeout(deb); deb = setTimeout(() => this.emit('search', this._v), 250); } });
    this.inp.addEventListener('change', e => { e.stopPropagation(); this.emit('change', this._v); });
    this.inp.addEventListener('keydown', e => { if (e.key === 'Enter' && !area) { this.inp.blur(); this.emit('submit', this._v); } });
    if (this.clr) this.clr.addEventListener('click', () => { this.value = ''; this.emit('input', ''); this.emit('change', ''); this.emit('search', ''); this.inp.focus(); });
    this.querySelector('.f-field').addEventListener('click', () => this.inp.focus());
  }
  fit() { this.inp.style.height = 'auto'; this.inp.style.height = Math.min(240, this.inp.scrollHeight) + 'px'; }
  render() {
    const l = this.a('label'); this.lab.textContent = l || ''; this.lab.hidden = !l;
    this.inp.placeholder = this.a('placeholder', this.localName === 'f-search' ? 'Search' : '');
    if (this.inp.tagName === 'INPUT') { const t = this.a('type', 'text'); this.inp.type = ['text', 'number', 'email', 'tel', 'url', 'password', 'search', 'time'].includes(t) ? t : 'text'; }
    else this.inp.rows = this.n('rows', 3);
    const im = this.a('inputmode'); if (im) this.inp.inputMode = im; const ml = this.a('maxlength'); if (ml) this.inp.maxLength = +ml;
    const v = this.a('value'); if (v != null && v !== this.__av) { this.__av = v; this.value = v; }
    const er = this.a('error'); this.err.textContent = er || ''; this.err.hidden = !er; if (er && er !== this.__er) shake(this.querySelector('.f-field')); this.__er = er;
    if (this.clr) this.clr.hidden = !this._v;
  }
  get value() { return this._v; } set value(v) { this._v = v == null ? '' : String(v); if (this.inp && this.inp.value !== this._v) { this.inp.value = this._v; if (this.localName === 'f-textarea') this.fit(); if (this.clr) this.clr.hidden = !this._v; } }
  focus() { this.inp && this.inp.focus(); }
}
define('f-input', class extends FText {});
define('f-textarea', class extends FText {});
define('f-search', class extends FText {});

class FPicker extends FEl {
  static get observedAttributes() { return ['label', 'options', 'value', 'placeholder', 'min', 'max', 'title'] }
  init() {
    this.innerHTML = `<label class="f-field-l" fg hidden></label><div class="f-field" fg role="button" tabindex="0"><span class="f-val"></span>${icon(this.localName === 'f-date' ? 'calendar' : 'chevron-down')}</div>`;
    this.lab = this.firstElementChild; this.val = this.querySelector('.f-val');
    const sv = this.querySelector('.f-field svg'); sv.style.cssText = 'width:18px;height:18px;color:var(--f-mute)';
    if (this._v == null) this._v = this.a('value');
    this.querySelector('.f-field').addEventListener('click', () => this.open());
  }
  async open() {
    const v = this.localName === 'f-date' ? await datePicker({ value: this._v, min: this.a('min'), max: this.a('max'), title: this.a('title') || this.a('label') })
      : await select({ title: this.a('title') || this.a('label') || this.a('placeholder') || 'Choose', options: this._opts ?? this.a('options'), value: this._v });
    if (v != null && v !== this._v) { this._v = v; this.paint(); jelly(this.val); this.emit('input', v); this.emit('change', v); }
  }
  paint() {
    let txt = null;
    if (this.localName === 'f-date') { const d = parseYmd(this._v); txt = d ? d.toLocaleDateString(undefined, { weekday: 'short', month: 'short', day: 'numeric', year: d.getFullYear() !== new Date().getFullYear() ? 'numeric' : undefined }) : null; }
    else { const o = parseOptions(this._opts ?? this.a('options')).find(x => String(x.value) === String(this._v)); txt = o ? o.label : this._v; }
    this.val.textContent = txt || this.a('placeholder', this.localName === 'f-date' ? 'Pick a date' : 'Choose'); this.val.classList.toggle('f-ph', !txt);
  }
  render() { const l = this.a('label'); this.lab.textContent = l || ''; this.lab.hidden = !l; const v = this.a('value'); if (v != null && v !== this.__av) { this.__av = v; this._v = v; } this.paint(); }
  get value() { return this._v; } set value(v) { this._v = v == null ? null : String(v); if (this.__ready) this.paint(); }
  set options(o) { this._opts = o; if (this.__ready) this.paint(); }
}
define('f-select', class extends FPicker {});
define('f-date', class extends FPicker {});

define('f-ask', class extends FEl {
  static get observedAttributes() { return ['placeholder', 'label'] }
  init() {
    this.innerHTML = `<label class="f-field-l" fg hidden></label><div class="f-ask-box" fg><textarea rows="1"></textarea><button class="f-ask-go" type="button" aria-label="Ask">${icon('send')}</button></div><div class="f-ask-out" fg></div>`;
    this.ta = this.querySelector('textarea'); this.out = this.querySelector('.f-ask-out'); this.go = this.querySelector('.f-ask-go'); this.lab = this.firstElementChild;
    this.ta.addEventListener('input', e => { e.stopPropagation(); this.ta.style.height = 'auto'; this.ta.style.height = Math.min(120, this.ta.scrollHeight) + 'px'; });
    this.ta.addEventListener('change', e => e.stopPropagation());
    this.ta.addEventListener('keydown', e => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); this.ask(); } });
    this.go.addEventListener('click', () => this.ask());
    const cached = this.a('cache') && Fitz.state.peek('_film.ask.' + this.a('cache')); if (cached) this.show(cached.answer, false);
  }
  render() { this.ta.placeholder = this.a('placeholder', 'Ask about this'); const l = this.a('label'); this.lab.textContent = l || ''; this.lab.hidden = !l; }
  async ask(q) {
    q = (q ?? this.ta.value).trim(); if (!q || this.busy) { if (!q) shake(this.querySelector('.f-ask-box')); return; }
    this.busy = true; this.go.innerHTML = SPIN_SVG; this.out.innerHTML = '<f-skeleton lines="3"></f-skeleton>';
    try {
      const tpl = this.a('prompt'); const prompt = tpl ? tpl.replace(/\{input\}/g, q) : q;
      const ans = await Fitz.ask(prompt, { json: flag(this, 'json'), system: this.a('system') || '' });
      this.show(ans, true); this._v = ans;
      if (this.a('cache')) Fitz.state.set('_film.ask.' + this.a('cache'), { q, answer: ans }).catch(() => {});
      this.emit('answer', ans); this.emit('change', ans);
    } catch (e) { this.out.innerHTML = `<f-banner tone="bad" title="Couldn't get an answer" text="${esc(e.message || '')}"></f-banner>`; }
    finally { this.busy = false; this.go.innerHTML = icon('send'); }
  }
  show(ans, anim) { this.out.innerHTML = ''; const el = mk(typeof ans === 'string' ? 'f-md' : 'f-code'); el.value = typeof ans === 'string' ? ans : JSON.stringify(ans, null, 2); this.out.appendChild(el); if (anim) playAnim(el, 'rise'); }
  get value() { return this._v; } set value(v) { this._v = v; if (this.__ready && v != null) this.show(v, false); }
});
define('f-refresh', class extends FEl {
  static get observedAttributes() { return ['label'] }
  init() { this.setAttribute('role', 'button'); this.addEventListener('click', () => { if (this.classList.contains('f-busy')) return; this.classList.add('f-busy'); Fitz.refresh().finally(() => this.classList.remove('f-busy')); }); this.off = on('refreshed', () => this.render()); this.t = setInterval(() => visible && this.render(), 30000); }
  unmounted() { clearInterval(this.t); }
  render() { const t = lastRefreshAt; this.innerHTML = `<f-icon name="refresh"></f-icon><span>${esc(this.a('label') || (t ? 'Updated ' + (ago(t) === 'now' ? 'just now' : ago(t) + ' ago') : 'Refresh'))}</span>`; }
});

/* ---------------- feedback ---------------- */
define('f-progress', class extends FEl {
  static get observedAttributes() { return ['value', 'max', 'kind', 'label', 'size'] }
  render() {
    const v = num(this._v ?? this.a('value'), 0), mx = this.n('max', 100) || 100, p = clamp(v / mx, 0, 1), k = this.a('kind', 'bar'), l = this.a('label');
    const sz = this.a('size'); if (sz) this.style.setProperty('--s', px(sz));
    if (k === 'ring') {
      const C = 2 * Math.PI * 24;
      if (!this.querySelector('.f-rv')) this.innerHTML = `<svg viewBox="0 0 56 56"><circle class="f-rt" cx="28" cy="28" r="24"/><circle class="f-rv" cx="28" cy="28" r="24" stroke-dasharray="${C}" stroke-dashoffset="${C}"/></svg><div class="f-rl"></div>`;
      requestAnimationFrame(() => { this.querySelector('.f-rv').style.strokeDashoffset = C * (1 - p); }); this.querySelector('.f-rl').textContent = l ?? Math.round(p * 100) + '%';
    } else if (k === 'beads') {
      const n = clamp(Math.round(mx), 1, 24);
      if (!this.querySelector('.f-beads') || this.querySelector('.f-beads').children.length !== n) this.innerHTML = `${l ? `<div class="f-pl"><span>${esc(l)}</span><span class="f-mono">${Math.round(v)} of ${n}</span></div>` : ''}<div class="f-beads">${'<i></i>'.repeat(n)}</div>`;
      [...this.querySelector('.f-beads').children].forEach((b, i) => { const was = b.classList.contains('on'); b.classList.toggle('on', i < Math.round(v)); if (!was && i < Math.round(v) && this.__painted) jelly(b); });
      const pl = this.querySelector('.f-pl .f-mono'); if (pl) pl.textContent = `${Math.round(v)} of ${n}`;
    } else {
      if (!this.querySelector('.f-pb')) this.innerHTML = `<div class="f-pl" hidden><span></span><span class="f-mono"></span></div><div class="f-pb"><i></i></div>`;
      const pl = this.querySelector('.f-pl'); pl.hidden = !l; if (l) { pl.firstChild.textContent = l; pl.lastChild.textContent = Math.round(p * 100) + '%'; }
      requestAnimationFrame(() => this.style.setProperty('--p', p));
    }
    this.setAttribute('role', 'progressbar'); this.setAttribute('aria-valuenow', Math.round(p * 100)); this.__painted = true;
  }
  get value() { return this._v ?? this.n('value'); } set value(v) { this._v = num(v); this.update(); }
});
const clock = s => { s = Math.max(0, Math.floor(s)); const h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60), x = s % 60; return (h ? h + ':' + String(m).padStart(2, '0') : String(m)) + ':' + String(x).padStart(2, '0'); };
class FClock extends FEl {
  static get observedAttributes() { return ['start', 'to', 'seconds', 'running'] }
  mounted() { clearInterval(this.t); this.t = setInterval(() => { if (visible) this.tick(); }, 1000); }
  unmounted() { clearInterval(this.t); }
  render() {
    if (this.localName === 'f-countdown') { const to = this.a('to'); const secs = this.a('seconds'); this.end = to ? toMs(to) : secs != null ? (this.__sk === secs ? this.end : now() + num(secs) * 1000) : now(); this.__sk = secs; this.fired = this.end <= now() && this.fired; }
    else { const st = this.a('start'); this.begin = st && st !== 'now' ? toMs(st) : (this.begin || now()); }
    this.tick();
  }
  tick() {
    if (this.localName === 'f-countdown') { const left = (this.end - now()) / 1000; this.textContent = clock(Math.ceil(left)); if (left <= 0 && !this.fired) { this.fired = true; pulse(this); haptic('heavy'); this.emit('done'); } }
    else if (this.getAttribute('running') !== 'false') this.textContent = clock((now() - this.begin) / 1000);
  }
}
define('f-timer', class extends FClock {});
define('f-countdown', class extends FClock {});
define('f-confetti', class extends FEl {
  static get observedAttributes() { return ['fire'] }
  mounted() { if (flag(this, 'auto')) setTimeout(() => this.fire(), 300); }
  render() { const f = this.getAttribute('fire'); if (f != null && f !== this.__f && flag(this, 'fire') && this.__f !== undefined) this.fire(); this.__f = f; }
  fire() { confetti(this.parentElement); }
});

/* ================================================= f-chart: one canvas renderer, morphing, scrub, pinch ================================================= */
const RANGE_Q = { '1D': ['1d', '5m'], '5D': ['5d', '30m'], '1W': ['5d', '30m'], '1M': ['1mo', '1d'], '3M': ['3mo', '1d'], '6M': ['6mo', '1d'], 'YTD': ['ytd', '1d'], '1Y': ['1y', '1d'], '2Y': ['2y', '1wk'], '5Y': ['5y', '1wk'], '10Y': ['10y', '1mo'], 'MAX': ['max', '1mo'], 'ALL': ['max', '1mo'] };
const DAY = 864e5;
const RANGE_MS = { '1D': DAY, '5D': 5 * DAY, '1W': 7 * DAY, '1M': 31 * DAY, '3M': 92 * DAY, '6M': 183 * DAY, '1Y': 366 * DAY, '2Y': 731 * DAY, '5Y': 1827 * DAY, '10Y': 3653 * DAY };
const TYPE_OPTS = { line: 'Line', area: 'Area', bar: 'Bars', candle: 'Candles', donut: 'Donut', spark: 'Spark' };
function niceTicks(lo, hi, n = 4) {
  if (!isFinite(lo) || !isFinite(hi)) return { lo: 0, hi: 1, ticks: [0, 1] };
  if (lo === hi) { const d = Math.abs(lo) * 0.05 || 1; lo -= d; hi += d; }
  const span = hi - lo, step0 = span / n, mag = Math.pow(10, Math.floor(Math.log10(step0))), r = step0 / mag;
  const step = (r >= 5 ? 10 : r >= 2 ? 5 : r >= 1.5 ? 2 : 1) * mag;
  const a = Math.floor(lo / step) * step, b = Math.ceil(hi / step) * step; const ticks = [];
  for (let v = a; v <= b + step / 2; v += step) ticks.push(+v.toPrecision(12));
  return { lo: a, hi: b, ticks };
}
function resample(arr, n) {
  if (!arr || !arr.length) return null; if (arr.length === n) return arr; const out = new Array(n);
  for (let i = 0; i < n; i++) { const t = n === 1 ? 0 : i / (n - 1) * (arr.length - 1); const a = Math.floor(t), b = Math.min(arr.length - 1, a + 1), f = t - a; out[i] = lerp(arr[a], arr[b], f); }
  return out;
}
function resampleObjs(arr, n, keys) { if (!arr || !arr.length) return null; const cols = {}; for (const k of keys) cols[k] = resample(arr.map(o => o[k]), n); return Array.from({ length: n }, (_, i) => { const o = { ...arr[Math.min(arr.length - 1, Math.round(i / Math.max(1, n - 1) * (arr.length - 1)))] }; for (const k of keys) o[k] = cols[k][i]; return o; }); }
function monoPath(g, xs, ys, smooth) {
  const n = xs.length; if (!n) return; g.moveTo(xs[0], ys[0]);
  if (!smooth || n < 3) { for (let i = 1; i < n; i++) g.lineTo(xs[i], ys[i]); return; }
  const d = [], m = [];
  for (let i = 0; i < n - 1; i++) d[i] = (ys[i + 1] - ys[i]) / ((xs[i + 1] - xs[i]) || 1);
  m[0] = d[0]; m[n - 1] = d[n - 2];
  for (let i = 1; i < n - 1; i++) m[i] = d[i - 1] * d[i] <= 0 ? 0 : (d[i - 1] + d[i]) / 2;
  for (let i = 0; i < n - 1; i++) { if (d[i] === 0) { m[i] = m[i + 1] = 0; continue; } const a = m[i] / d[i], b = m[i + 1] / d[i], s = a * a + b * b; if (s > 9) { const t = 3 / Math.sqrt(s); m[i] = t * a * d[i]; m[i + 1] = t * b * d[i]; } }
  for (let i = 0; i < n - 1; i++) { const h = (xs[i + 1] - xs[i]) / 3; g.bezierCurveTo(xs[i] + h, ys[i] + m[i] * h, xs[i + 1] - h, ys[i + 1] - m[i + 1] * h, xs[i + 1], ys[i + 1]); }
}
const rgba = (c, a) => { const h = hex(c); return `rgba(${parseInt(h.slice(1, 3), 16)},${parseInt(h.slice(3, 5), 16)},${parseInt(h.slice(5, 7), 16)},${a})`; };
function xLabel(t, span) {
  const d = new Date(t);
  if (span <= 2 * DAY) return d.toLocaleTimeString(undefined, { hour: 'numeric', minute: '2-digit' });
  if (span <= 10 * DAY) return d.toLocaleDateString(undefined, { weekday: 'short', day: 'numeric' });
  if (span <= 400 * DAY) return d.toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
  if (span <= 3 * 366 * DAY) return d.toLocaleDateString(undefined, { month: 'short', year: '2-digit' });
  return String(d.getFullYear());
}
const tipDate = (t, span) => new Date(t).toLocaleString(undefined, span <= 2 * DAY ? { hour: 'numeric', minute: '2-digit', month: 'short', day: 'numeric' } : { month: 'short', day: 'numeric', year: 'numeric' });

define('f-chart', class extends FEl {
  static get observedAttributes() { return ['source', 'types', 'ranges', 'type', 'range', 'data', 'x', 'y', 'bind-type', 'bind-range', 'height', 'compare', 'annotations', 'smooth', 'fill', 'legend', 'axis', 'colors', 'format', 'currency', 'labels', 'o', 'h', 'l', 'c'] }
  init() {
    this.innerHTML = '';
    this.head = this.gen('div', 'f-ch-head'); this.head.hidden = true;
    this.cvw = this.gen('div', 'f-ch-cv'); this.cv = mk('canvas'); this.tip = mk('div', 'f-ch-tip'); this.msg = mk('div', 'f-ch-msg'); this.msg.hidden = true;
    this.zb = mk('button', 'f-ch-zoom'); this.zb.textContent = 'Reset zoom'; this.zb.hidden = true; this.zb.addEventListener('click', () => { this.zoom = null; this.zb.hidden = true; this.relayout(true); });
    this.cvw.append(this.cv, this.tip, this.msg, this.zb);
    this.ctl = this.gen('div', 'f-ch-ctl'); this.ctl.hidden = true;
    this.lg = this.gen('f-legend'); this.lg.hidden = true;
    this.append(this.head, this.cvw, this.ctl, this.lg);
    this.st = { type: null, range: null }; this.data = null; this.cur = null; this.zoom = null; this.ptrs = new Map();
    this.cv.setAttribute('role', 'img');
    if ('ResizeObserver' in window) { let w0 = 0; new ResizeObserver(() => { const w = this.cvw.clientWidth; if (w && w !== w0) { w0 = w; this.relayout(false); } }).observe(this.cvw); }
    this.offs = [on('theme', () => { this.pal = null; this.relayout(false); }), on('visible', v => { if (v) this.relayout(false); }), on('refreshed', () => { if (this.sym) this.load(true); })];
    if (D.fonts && D.fonts.ready) D.fonts.ready.then(() => this.relayout(false));
    this.cv.addEventListener('pointerdown', e => this.pdown(e)); this.cv.addEventListener('pointermove', e => this.pmove(e));
    this.cv.addEventListener('pointerup', e => this.pup(e)); this.cv.addEventListener('pointercancel', e => this.pup(e)); this.cv.addEventListener('pointerleave', e => { if (e.pointerType === 'mouse') this.endScrub(); });
    this.cv.addEventListener('dblclick', () => { if (this.zoom) { this.zoom = null; this.zb.hidden = true; this.relayout(true); } });
  }
  get type() { return this.st.type || this.a('type') || (this.a('types') ? list(this.a('types'))[0] : 'line'); }
  get H() { return this.n('height', this.type === 'spark' ? 48 : this.type === 'donut' ? 200 : 220); }
  render() {
    const src = this.a('source');
    if (src) { if (src !== this.__src) { this.__src = src; this.setupStock(src); } }
    else if (!this.__bound0) { this.__bound0 = true; queueMicrotask(() => this.setupBound()); }
    else this.relayout(true);
  }
  /* ---------- one-attribute stock mode ---------- */
  setupStock(src) {
    const m = /^(stock|ticker|symbol):\s*(.+)$/i.exec(src); if (!m) { this.fail('Unknown source "' + src + '"'); return; }
    this.sym = m[2].trim().toUpperCase(); this.pkey = '_film.ch.' + this.sym;
    const types = list(this.a('types') || 'line,area,candle'), ranges = list(this.a('ranges') || '1D,1W,1M,1Y,5Y').map(r => r.toUpperCase());
    const saved = Fitz.state.peek(this.pkey) || {};
    this.st.type = types.includes(saved.type) ? saved.type : (types.includes(this.a('type')) ? this.a('type') : types[0]);
    this.st.range = ranges.includes(saved.range) ? saved.range : ranges.includes((this.a('range') || '').toUpperCase()) ? this.a('range').toUpperCase() : ranges.includes('1M') ? '1M' : ranges[0];
    this.buildControls(types, ranges, v => { this.st.type = v; this.savePrefs(); this.relayout(true); }, v => { this.st.range = v; this.savePrefs(); this.load(false); });
    this.head.hidden = false;
    if (saved.pts && saved.range === this.st.range) this.setSeries(this.stockSeries(saved.pts, saved.cmp), false);
    this.load(false);
  }
  stockSeries(pts, cmp) {
    const s = [{ name: this.sym, pts }];
    if (cmp && cmp.length) { const base = pts[0] && pts[0].c; s[0].pts = pts.map(p => ({ ...p, raw: p.y, y: (p.c / base - 1) * 100 })); for (const c of cmp) { const b = c.pts[0] && c.pts[0].c; s.push({ name: c.sym, pts: c.pts.map(p => ({ ...p, raw: p.c, y: (p.c / b - 1) * 100 })) }); } this.pct = true; }
    else this.pct = false;
    return { series: s, time: true };
  }
  async load(silent) {
    const range = this.st.range, [r, iv] = RANGE_Q[range] || ['1mo', '1d']; const tok = this.ltok = {};
    if (!this.data) this.loading(true);
    try {
      const toPts = h => (h && h.candles || []).filter(c => isNum(c.c)).map(c => ({ x: toMs(c.t), y: +c.c, o: +c.o, h: +c.h, l: +c.l, c: +c.c, v: c.v }));
      const h = await Fitz.stocks.history(this.sym, { range: r, interval: iv });
      const cmpSyms = list(this.a('compare')); const cmp = [];
      for (const cs of cmpSyms) { try { cmp.push({ sym: cs.toUpperCase(), pts: toPts(await Fitz.stocks.history(cs, { range: r, interval: iv })) }); } catch (e) {} }
      if (tok !== this.ltok) return;
      const pts = toPts(h); this.currency = h && h.currency;
      if (!pts.length) { this.fail('No data for ' + this.sym); return; }
      this.loading(false); this.zoom = null; this.zb.hidden = true;
      this.setSeries(this.stockSeries(pts, cmp), true);
      const step = Math.max(1, Math.ceil(pts.length / 160));
      Fitz.state.set(this.pkey, { type: this.st.type, range, at: now(), pts: pts.filter((_, i) => i % step === 0 || i === pts.length - 1), cmp: cmp.map(c => ({ sym: c.sym, pts: c.pts.filter((_, i) => i % step === 0 || i === c.pts.length - 1) })) }).catch(() => {});
    } catch (e) { if (tok !== this.ltok) return; if (!this.data) this.fail(`Couldn't load ${this.sym}`, true); else if (!silent) toast(`Couldn't refresh ${this.sym}`, { tone: 'bad' }); }
  }
  savePrefs() { if (!this.pkey) return; const s = Fitz.state.peek(this.pkey) || {}; Fitz.state.set(this.pkey, { ...s, type: this.st.type, range: this.st.range }).catch(() => {}); }
  buildControls(types, ranges, onType, onRange) {
    this.ctl.innerHTML = '';
    if (ranges && ranges.length > 1) { this.rctl = segCtl(ranges.join(','), this.st.range, v => { haptic('tick'); onRange(v); }, { small: true }); this.rctl.el.classList.add('f-ch-ranges'); this.ctl.appendChild(this.rctl.el); }
    if (types && types.length > 1) { this.tctl = segCtl(types.map(t => `${t}:${TYPE_OPTS[t] || t}`).join(','), this.st.type, v => { haptic('tick'); onType(v); }, { small: true, icons: true }); this.ctl.appendChild(this.tctl.el); }
    this.ctl.hidden = !this.ctl.children.length;
  }
  /* ---------- bound mode ---------- */
  setupBound() {
    const L = this.__bound || EMPTY;
    const bt = this.a('bind-type'), br = this.a('bind-range');
    const types = this.a('types') ? list(this.a('types')) : null, ranges = this.a('ranges') ? list(this.a('ranges')).map(r => r.toUpperCase()) : null;
    if (types || ranges) {
      if (!this.st.type) this.st.type = this.a('type') || (types && types[0]) || 'line';
      if (!this.st.range && ranges) this.st.range = (this.a('range') || '').toUpperCase() || ranges[ranges.length > 2 ? 2 : 0];
      this.buildControls(types, ranges, v => { if (bt) pathSet(bt, v, L); else { this.st.type = v; this.relayout(true); } flushStore(); }, v => { if (br) pathSet(br, v, L); else { this.st.range = v; this.relayout(true); } flushStore(); });
    }
    if (bt) effect(() => { const v = evalExpr(bt, L); if (v && v !== this.st.type) { this.st.type = String(v); this.tctl && this.tctl.set(v); this.relayout(true); } }, this);
    if (br) effect(() => { const v = evalExpr(br, L); if (v && String(v).toUpperCase() !== this.st.range) { this.st.range = String(v).toUpperCase(); this.rctl && this.rctl.set(this.st.range); this.zoom = null; this.relayout(true); } }, this);
    const d = this.a('data');
    if (this._rows !== undefined) this.setRows(this._rows);
    else if (d && /^\s*\[/.test(d)) { try { this.setRows(JSON.parse(d)); } catch (e) { this.fail('Bad data'); } }
    else if (d) effect(() => { const v = evalExpr(d, L); const raw = v == null ? null : clone(unwrap(v)); this.setRows(raw); }, this);
    else this.empty();
  }
  set rows(v) { this._rows = v; if (this.__ready) this.setRows(v); }
  setRows(rows) {
    if (!Array.isArray(rows) || !rows.length) { this.data ? this.setSeries({ series: [], time: false }, true) : this.empty(); return; }
    const k0 = rows[0] && typeof rows[0] === 'object' ? Object.keys(rows[0]) : [];
    const xk = this.a('x') || ['t', 'time', 'date', 'x', 'label', 'name'].find(k => k0.includes(k));
    const pick = (a, cands) => this.a(a) || cands.find(k => k0.includes(k));
    const ok = pick('o', ['open', 'o']), hk = pick('h', ['high', 'h']), lk = pick('l', ['low', 'l']), ck = pick('c', ['close', 'c']);
    let yks = this.a('y') ? list(this.a('y')) : [['y', 'value', 'close', 'v', 'c', 'count', 'amount'].find(k => k0.includes(k)) || k0.find(k => k !== xk && rows.every(r => isNum(r[k])))].filter(Boolean);
    if (typeof rows[0] !== 'object') { rows = rows.map((v, i) => ({ x: i, y: v })); yks = ['y']; }
    const xs = rows.map((r, i) => typeof rows[0] === 'object' ? (xk ? r[xk] : i) : i);
    const time = xs.every(x => typeof x === 'number' ? x > 1e9 : !isNaN(toMs(x)) && /\d{4}-\d{2}|:\d{2}/.test(String(x)));
    const labels = list(this.a('labels'));
    const series = yks.map((yk, si) => ({ name: labels[si] || yk, pts: rows.map((r, i) => ({ x: time ? toMs(xs[i]) : i, label: xs[i], y: num(typeof rows[0] === 'object' ? r[yk] : r, NaN), o: ok ? num(r[ok], NaN) : NaN, h: hk ? num(r[hk], NaN) : NaN, l: lk ? num(r[lk], NaN) : NaN, c: ck ? num(r[ck], NaN) : NaN })).filter(p => isFinite(p.y) || isFinite(p.c)).map(p => (isFinite(p.y) ? p : { ...p, y: p.c })) }));
    this.setSeries({ series, time }, !!this.data);
  }
  setSeries(data, anim) { this.data = data; this.loading(false); this.msg.hidden = true; this.relayout(anim); }
  loading(on) { if (on) { this.msg.hidden = false; this.msg.innerHTML = `<f-skeleton kind="chart" height="${this.H}" style="position:absolute;inset:0"></f-skeleton>`; } else if (this.msg.querySelector('f-skeleton')) this.msg.hidden = true; }
  empty() { this.msg.hidden = false; this.msg.textContent = 'No data yet'; this.sizeCanvas(); }
  fail(text, retry) {
    this.msg.hidden = false; this.msg.innerHTML = `<div><div>${esc(text)}</div>${retry ? '<f-button size="s" variant="soft" style="margin-top:8px">Retry</f-button>' : ''}</div>`;
    const b = this.msg.querySelector('f-button'); if (b) b.addEventListener('click', () => this.load(false)); this.sizeCanvas();
  }
  /* ---------- palette ---------- */
  palette() {
    if (this.pal) return this.pal;
    const v = n => hex(cssVar('--f-' + n));
    const cols = list(this.a('colors'));
    const series = (cols.length ? cols : ['c1', 'c2', 'c3', 'c4', 'c5', 'c6']).map(c => c.startsWith('#') ? c : v(c));
    return this.pal = { series, ok: v('ok'), bad: v('bad'), dim: v('dim'), mute: v('mute'), text: v('text'), line: cssVar('--f-line'), bg: v('bg'), accent: v('accent'), mono: cssVar('--f-font-mono') || 'monospace', display: cssVar('--f-font-display') || 'serif' };
  }
  sizeCanvas() { const w = this.cvw.clientWidth || 300, h = this.H, dpr = devicePixelRatio || 1; if (this.cv.width !== Math.round(w * dpr) || this.cv.height !== Math.round(h * dpr)) { this.cv.width = Math.round(w * dpr); this.cv.height = Math.round(h * dpr); } this.cv.style.height = h + 'px'; this.cvw.style.height = h + 'px'; return { W: w, H: h, dpr }; }
  /* ---------- scene ---------- */
  visibleSeries() {
    let series = (this.data && this.data.series) || [];
    const rg = this.st.range;
    if (!this.sym && this.data && this.data.time && rg && rg !== 'MAX' && rg !== 'ALL') {
      const last = Math.max(...series.map(s => s.pts.length ? s.pts[s.pts.length - 1].x : -Infinity));
      const cut = rg === 'YTD' ? new Date(new Date(last).getFullYear(), 0, 1).getTime() : last - (RANGE_MS[rg] || Infinity);
      series = series.map(s => ({ ...s, pts: s.pts.filter(p => p.x >= cut) }));
    }
    return series;
  }
  build() {
    const { W, H } = this.sizeCanvas(); const P = this.palette(); const type = this.type;
    const series = this.visibleSeries(); const n = Math.max(0, ...series.map(s => s.pts.length));
    const sc = { type, W, H, lines: [], bars: [], candles: [], donut: null, ticks: [], xl: [], n };
    if (!n) return sc;
    if (type === 'donut') {
      const pts = series[0].pts.filter(p => p.y > 0); const tot = pts.reduce((a, p) => a + p.y, 0) || 1;
      const r = Math.min(W, H) / 2 - 8; let a = -Math.PI / 2; const gap = pts.length > 1 ? 0.025 : 0;
      sc.donut = { cx: W / 2, cy: H / 2, r, ir: r * 0.64, total: tot, slices: pts.map((p, i) => { const s = { a0: a + gap / 2, a1: a + p.y / tot * Math.PI * 2 - gap / 2, color: P.series[i % P.series.length], label: String(p.label ?? i), value: p.y }; a += p.y / tot * Math.PI * 2; return s; }) };
      return sc;
    }
    const spark = type === 'spark'; const ax = spark ? 'none' : (this.a('axis') || 'both');
    const pad = { l: spark ? 2 : 2, r: ax === 'both' || ax === 'y' ? 50 : spark ? 2 : 8, t: spark ? 4 : 12, b: ax === 'both' || ax === 'x' ? 22 : spark ? 4 : 8 };
    let i0 = 0, i1 = n - 1; if (this.zoom && !spark) { i0 = clamp(this.zoom.i0, 0, n - 1); i1 = clamp(this.zoom.i1, i0 + 1, n - 1); }
    const a = Math.floor(i0), b = Math.ceil(i1);
    const band = type === 'bar' || type === 'candle';
    const PW = W - pad.l - pad.r, PH = H - pad.t - pad.b;
    let lo = Infinity, hi = -Infinity;
    for (const s of series) for (let i = a; i <= b && i < s.pts.length; i++) { const p = s.pts[i]; if (type === 'candle' && isFinite(p.h)) { lo = Math.min(lo, p.l); hi = Math.max(hi, p.h); } else { lo = Math.min(lo, p.y); hi = Math.max(hi, p.y); } }
    if (type === 'bar') { lo = Math.min(lo, 0); hi = Math.max(hi, 0); }
    const padY = (hi - lo) * 0.08 || Math.abs(hi) * 0.05 || 1; let nt = niceTicks(type === 'bar' && lo >= 0 ? 0 : lo - padY, hi + padY, H < 140 ? 3 : 4);
    if (spark) nt = { lo: lo - padY / 2, hi: hi + padY / 2, ticks: [] };
    const X = i => band ? pad.l + (i - i0 + 0.5) * PW / (i1 - i0 + 1) : pad.l + (i - i0) / ((i1 - i0) || 1) * PW;
    const Y = v => pad.t + (nt.hi - v) / ((nt.hi - nt.lo) || 1) * PH;
    Object.assign(sc, { pad, i0, i1, a, b, lo: nt.lo, hi: nt.hi, X, Y, PW, PH, ax });
    sc.ticks = ax === 'both' || ax === 'y' ? nt.ticks.filter(t => t >= nt.lo - 1e-9 && t <= nt.hi + 1e-9).map(t => ({ y: Y(t), v: t })) : [];
    const first = series[0].pts[a], last = series[0].pts[Math.min(b, series[0].pts.length - 1)];
    const trend = last && first ? last.y >= first.y : true;
    const colorOf = si => this.sym && !this.pct ? (trend ? P.ok : P.bad) : P.series[si % P.series.length];
    const showFill = type === 'area' || spark || (type === 'line' && flag(this, 'fill'));
    if (type === 'line' || type === 'area' || spark) {
      series.forEach((s, si) => { const xs = [], ys = [], idx = []; for (let i = a; i <= b && i < s.pts.length; i++) { xs.push(X(i)); ys.push(Y(s.pts[i].y)); idx.push(i); } sc.lines.push({ color: colorOf(si), xs, ys, idx, fill: showFill ? (series.length > 1 ? 0.12 : 0.28) : 0, w: spark ? 1.6 : 2 }); });
    } else if (type === 'bar') {
      const bw = PW / (i1 - i0 + 1); const ns = series.length; const base = Y(clamp(0, nt.lo, nt.hi));
      series.forEach((s, si) => { for (let i = a; i <= b && i < s.pts.length; i++) { const w = Math.max(1, bw * 0.72 / ns); const x = X(i) - bw * 0.36 + w * si + w / 2; const y = Y(s.pts[i].y); sc.bars.push({ x, w: Math.max(1, w - (ns > 1 ? 1 : 0)), y, base, color: s.pts[i].y < 0 && ns === 1 ? P.bad : colorOf(si), i }); } });
    } else if (type === 'candle') {
      const bw = PW / (i1 - i0 + 1); const s = series[0];
      for (let i = a; i <= b && i < s.pts.length; i++) { const p = s.pts[i]; const o = isFinite(p.o) ? p.o : (s.pts[i - 1] ? s.pts[i - 1].y : p.y), c = isFinite(p.c) ? p.c : p.y, h = isFinite(p.h) ? p.h : Math.max(o, c), l = isFinite(p.l) ? p.l : Math.min(o, c); sc.candles.push({ x: X(i), w: Math.max(1, bw * 0.62), o: Y(o), c: Y(c), h: Y(h), l: Y(l), up: c >= o, i }); }
    }
    if (ax === 'both' || ax === 'x') {
      const cnt = Math.max(2, Math.min(5, Math.floor(PW / 70))); const pts = series[0].pts; const span = this.data.time && last && first ? last.x - first.x : 0;
      for (let k = 0; k < cnt; k++) { const i = Math.round(a + (Math.min(b, pts.length - 1) - a) * (k / (cnt - 1))); const p = pts[i]; if (!p) continue; sc.xl.push({ x: X(i), text: this.data.time ? xLabel(p.x, span) : String(p.label ?? i), align: k === 0 ? 'left' : k === cnt - 1 ? 'right' : 'center' }); }
      sc.span = span;
    }
    return sc;
  }
  relayout(anim) {
    if (!this.__ready || !this.data) { if (this.__ready && !this.data) this.sizeCanvas(); return; }
    const sc = this.build(); const t = this.type;
    this.cv.setAttribute('aria-label', `${t} chart${this.sym ? ' of ' + this.sym : ''}`);
    this.updateHead(); this.updateLegend();
    if (!anim || reduced || !visible || !this.cur || !this.cur.n) { cancelAnimationFrame(this.raf); this.from = null; this.target = sc; this.cur = sc; this.draw(); return; }
    this.from = this.cur; this.target = sc; this.t0 = performance.now(); this.sp = springOf();
    cancelAnimationFrame(this.raf);
    const step = () => {
      const tl = clamp((performance.now() - this.t0) / this.sp.ms, 0, 1); const p = this.sp.fn(tl);
      this.cur = this.mix(this.from, this.target, p, tl); this.draw();
      if (tl < 1 && visible) this.raf = requestAnimationFrame(step); else { this.cur = this.target; this.from = null; this.draw(); }
    };
    this.raf = requestAnimationFrame(step);
    clearTimeout(this.fin); this.fin = setTimeout(() => { if (this.from && this.target === sc) { cancelAnimationFrame(this.raf); this.cur = sc; this.from = null; this.draw(); } }, this.sp.ms + 250);
  }
  rep(sc) { if (sc.lines.length) return sc.lines[0]; if (sc.bars.length) return { xs: sc.bars.map(b => b.x), ys: sc.bars.map(b => b.y) }; if (sc.candles.length) return { xs: sc.candles.map(c => c.x), ys: sc.candles.map(c => c.c) }; return null; }
  /** Morph between scenes: lines interpolate, bars grow from the baseline, candles unfold, donuts sweep. */
  mix(A, B, p, tl) {
    const out = { ...B, lines: [], bars: [], candles: [], donut: null, ghost: null, tl };
    const same = (A.type === B.type) || ((A.type === 'line' || A.type === 'area') && (B.type === 'line' || B.type === 'area'));
    if (!same) out.ghost = { sc: A, alpha: 1 - tl };
    const repA = this.rep(A);
    out.lines = B.lines.map((L, si) => {
      const n = L.xs.length; const src = same && A.lines[si] ? A.lines[si] : same && A.lines[0] ? A.lines[0] : repA;
      if (!src || !src.xs.length) return { ...L, ys: L.ys.map(y => lerp(B.pad.t + B.PH, y, p)) };
      const xs = resample(src.xs, n), ys = resample(src.ys, n);
      return { ...L, xs: L.xs.map((x, i) => lerp(xs[i], x, p)), ys: L.ys.map((y, i) => lerp(ys[i], y, p)), fill: lerp(same ? (A.lines[si] || A.lines[0] || {}).fill || 0 : 0, L.fill, tl) };
    });
    if (B.bars.length) {
      const prev = A.type === 'bar' ? resampleObjs(A.bars, B.bars.length, ['x', 'w', 'y', 'base']) : null;
      out.bars = B.bars.map((b, i) => prev ? { ...b, x: lerp(prev[i].x, b.x, p), w: lerp(prev[i].w, b.w, p), y: lerp(prev[i].y, b.y, p), base: lerp(prev[i].base, b.base, p) } : { ...b, y: lerp(b.base, b.y, p) });
    }
    if (B.candles.length) {
      const n = B.candles.length; const prev = A.type === 'candle' ? resampleObjs(A.candles, n, ['x', 'w', 'o', 'c', 'h', 'l']) : null; const ry = repA ? resample(repA.ys, n) : null; const rx = repA ? resample(repA.xs, n) : null;
      out.candles = B.candles.map((c, i) => { if (prev) return { ...c, x: lerp(prev[i].x, c.x, p), w: lerp(prev[i].w, c.w, p), o: lerp(prev[i].o, c.o, p), c: lerp(prev[i].c, c.c, p), h: lerp(prev[i].h, c.h, p), l: lerp(prev[i].l, c.l, p) }; const y0 = ry ? ry[i] : c.c, x0 = rx ? rx[i] : c.x; return { ...c, x: lerp(x0, c.x, p), w: c.w * clamp(tl * 1.6, 0, 1), o: lerp(y0, c.o, p), c: lerp(y0, c.c, p), h: lerp(y0, c.h, p), l: lerp(y0, c.l, p) }; });
    }
    if (B.donut) {
      const d = B.donut; const pa = A.donut && A.donut.slices;
      out.donut = { ...d, slices: d.slices.map((s, i) => { const q = pa && pa[i]; if (q) return { ...s, a0: lerp(q.a0, s.a0, p), a1: lerp(q.a1, s.a1, p) }; const st = -Math.PI / 2; return { ...s, a0: st + (s.a0 - st) * p, a1: st + (s.a1 - st) * p }; }), r: d.r * (pa ? 1 : lerp(0.85, 1, p)) };
    }
    if (A.ticks && A.ticks.length && same) out.oldTicks = A.ticks;
    return out;
  }
  /* ---------- drawing ---------- */
  draw() {
    const sc = this.cur; if (!sc) return; const { W, H } = sc; const dpr = devicePixelRatio || 1; const P = this.palette();
    const g = this.cv.getContext('2d'); g.setTransform(dpr, 0, 0, dpr, 0, 0); g.clearRect(0, 0, W, H);
    const tl = sc.tl ?? 1;
    const mono = `500 10px ${P.mono}`;
    if (sc.pad && sc.ax !== 'none') {
      g.font = mono; g.textBaseline = 'middle';
      const grid = (ticks, alpha) => { g.globalAlpha = alpha; for (const t of ticks) { g.strokeStyle = P.line; g.lineWidth = 1; g.beginPath(); g.moveTo(sc.pad.l, Math.round(t.y) + 0.5); g.lineTo(W - sc.pad.r + 4, Math.round(t.y) + 0.5); g.stroke(); g.fillStyle = P.mute; g.textAlign = 'left'; g.fillText(this.yfmt(t.v), W - sc.pad.r + 8, t.y); } };
      if (sc.oldTicks && tl < 1) grid(sc.oldTicks, (1 - tl) * 0.9);
      grid(sc.ticks, tl < 1 ? tl : 1);
      g.globalAlpha = tl < 1 ? tl : 1; g.fillStyle = P.mute; g.textBaseline = 'alphabetic';
      for (const l of sc.xl) { g.textAlign = l.align; g.fillText(l.text, l.align === 'left' ? Math.max(sc.pad.l, l.x) : l.align === 'right' ? Math.min(W - sc.pad.r, l.x) : l.x, H - 5); }
      g.globalAlpha = 1;
    }
    if (sc.ghost && sc.ghost.alpha > 0.01) { g.globalAlpha = sc.ghost.alpha; this.paint(g, sc.ghost.sc, P, true); g.globalAlpha = 1; }
    this.paint(g, sc, P, false);
    this.paintAnnotations(g, sc, P);
    if (this.scrub != null) this.paintScrub(g, sc, P);
  }
  paint(g, sc, P, ghost) {
    const bottom = sc.pad ? sc.pad.t + sc.PH : sc.H;
    for (const L of sc.lines) {
      if (L.xs.length < 2) continue; const smooth = this.hasAttribute('smooth') ? flag(this, 'smooth') : (sc.type !== 'line' || !this.sym);
      if (L.fill > 0.005) { const gr = g.createLinearGradient(0, Math.min(...L.ys), 0, bottom); gr.addColorStop(0, rgba(L.color, L.fill)); gr.addColorStop(1, rgba(L.color, 0)); g.beginPath(); monoPath(g, L.xs, L.ys, smooth); g.lineTo(L.xs[L.xs.length - 1], bottom); g.lineTo(L.xs[0], bottom); g.closePath(); g.fillStyle = gr; g.fill(); }
      g.beginPath(); monoPath(g, L.xs, L.ys, smooth); g.strokeStyle = L.color; g.lineWidth = L.w; g.lineJoin = 'round'; g.lineCap = 'round'; g.stroke();
    }
    if (!ghost && sc.lines.length && this.sym && sc.type !== 'spark' && this.scrub == null && !this.zoom) { const L = sc.lines[0]; const x = L.xs[L.xs.length - 1], y = L.ys[L.ys.length - 1]; g.fillStyle = rgba(L.color, 0.22); g.beginPath(); g.arc(x, y, 7, 0, 7); g.fill(); g.fillStyle = L.color; g.beginPath(); g.arc(x, y, 3.2, 0, 7); g.fill(); }
    for (const b of sc.bars) { const top = Math.min(b.y, b.base), h = Math.abs(b.base - b.y); const r = Math.min(4, b.w / 3, h); g.fillStyle = (this.scrub != null && !ghost && this.scrubI !== b.i) ? rgba(b.color, 0.45) : b.color; g.beginPath(); if (g.roundRect) g.roundRect(b.x - b.w / 2, top, b.w, Math.max(0.5, h), b.y <= b.base ? [r, r, 0, 0] : [0, 0, r, r]); else g.rect(b.x - b.w / 2, top, b.w, Math.max(0.5, h)); g.fill(); }
    for (const c of sc.candles) { const col = c.up ? P.ok : P.bad; g.strokeStyle = col; g.fillStyle = col; g.lineWidth = 1; g.beginPath(); g.moveTo(Math.round(c.x) + 0.5, c.h); g.lineTo(Math.round(c.x) + 0.5, c.l); g.stroke(); const top = Math.min(c.o, c.c), h = Math.max(1, Math.abs(c.o - c.c)); g.fillRect(c.x - c.w / 2, top, c.w, h); }
    if (sc.donut) {
      const d = sc.donut;
      d.slices.forEach((s, i) => { if (s.a1 <= s.a0) return; const sel = !ghost && this.sel === i; const off = sel ? 6 : 0; const mid = (s.a0 + s.a1) / 2; const cx = d.cx + Math.cos(mid) * off, cy = d.cy + Math.sin(mid) * off; g.beginPath(); g.arc(cx, cy, d.r, s.a0, s.a1); g.arc(cx, cy, d.ir, s.a1, s.a0, true); g.closePath(); g.fillStyle = this.sel != null && !sel && !ghost ? rgba(s.color, 0.4) : s.color; g.fill(); });
      if (!ghost) { const s = this.sel != null ? d.slices[this.sel] : null; g.textAlign = 'center'; g.fillStyle = P.text; g.textBaseline = 'alphabetic'; let txt = this.yfmt(s ? s.value : d.total, true); let fs = Math.round(d.ir * 0.42); g.font = `600 ${fs}px ${P.display}`; if (g.measureText(txt).width > d.ir * 1.6) { const f = this.a('format'); txt = f && f.startsWith('currency') ? fmt(s ? s.value : d.total, 'currency-compact', { currency: this.a('currency') }) : fmt(s ? s.value : d.total, 'compact'); } while (fs > 12 && g.measureText(txt).width > d.ir * 1.6) { fs -= 2; g.font = `600 ${fs}px ${P.display}`; } g.fillText(txt, d.cx, d.cy + d.ir * 0.12); g.font = `500 12px ${cssVar('--f-font-ui')}`; g.fillStyle = P.dim; g.fillText(s ? `${s.label} · ${Math.round(s.value / d.total * 100)}%` : 'Total', d.cx, d.cy + d.ir * 0.12 + 18); }
    }
  }
  paintAnnotations(g, sc, P) {
    let an = this._ann ?? this.a('annotations'); if (!an || !sc.Y) return;
    if (typeof an === 'string') { try { an = JSON.parse(an); } catch (e) { return; } }
    g.save(); g.setLineDash([4, 4]); g.font = `600 10px ${P.mono}`;
    for (const a of an) {
      g.strokeStyle = a.color ? (a.color.startsWith('#') ? a.color : hex(cssVar('--f-' + a.color))) : P.dim; g.fillStyle = g.strokeStyle;
      if (a.y != null) { const y = sc.Y(+a.y); if (y < sc.pad.t || y > sc.pad.t + sc.PH) continue; g.beginPath(); g.moveTo(sc.pad.l, y); g.lineTo(sc.W - sc.pad.r, y); g.stroke(); if (a.label) { g.textAlign = 'left'; g.fillText(a.label, sc.pad.l + 4, y - 5); } }
      else if (a.x != null) { const pts = this.visibleSeries()[0].pts; const t = toMs(a.x); let i = pts.findIndex(p => p.x >= t); if (!this.data.time) i = +a.x; if (i < 0) continue; const x = sc.X(i); g.beginPath(); g.moveTo(x, sc.pad.t); g.lineTo(x, sc.pad.t + sc.PH); g.stroke(); if (a.label) { g.textAlign = 'center'; g.fillText(a.label, x, sc.pad.t + 8); } }
    }
    g.restore();
  }
  paintScrub(g, sc, P) {
    const i = this.scrubI; if (i == null || !sc.X) return; const x = sc.X(i);
    g.strokeStyle = P.dim; g.lineWidth = 1; g.globalAlpha = 0.6; g.beginPath(); g.moveTo(Math.round(x) + 0.5, sc.pad.t); g.lineTo(Math.round(x) + 0.5, sc.pad.t + sc.PH); g.stroke(); g.globalAlpha = 1;
    for (const L of sc.lines) { const k = L.idx.indexOf(i); if (k < 0) continue; g.fillStyle = P.bg; g.beginPath(); g.arc(L.xs[k], L.ys[k], 5.5, 0, 7); g.fill(); g.fillStyle = L.color; g.beginPath(); g.arc(L.xs[k], L.ys[k], 4, 0, 7); g.fill(); }
  }
  yfmt(v, big) {
    const f = this.a('format'); if (this.pct) return fmt(v, 'percent', { decimals: Math.abs(v) < 10 ? 1 : 0, signed: true });
    if (f) return fmt(v, f, { currency: this.a('currency') || this.currency, decimals: big ? undefined : (Math.abs(v) >= 1000 ? 0 : undefined) });
    if (this.sym) return fmt(v, 'number', { decimals: Math.abs(v) >= 1000 ? 0 : 2 });
    return Math.abs(v) >= 1e4 ? fmt(v, 'compact') : fmt(v, 'number');
  }
  /* ---------- head + legend ---------- */
  updateHead(i) {
    if (!this.sym || !this.data) return; const s = this.visibleSeries()[0]; if (!s || !s.pts.length) return;
    const a = this.cur && this.cur.a != null ? this.cur.a : 0; const first = s.pts[Math.max(0, Math.floor(this.zoom ? this.zoom.i0 : 0))]; const p = s.pts[i ?? Math.min(s.pts.length - 1, this.zoom ? Math.ceil(this.zoom.i1) : s.pts.length - 1)];
    const val = this.pct ? (p.raw ?? p.c) : p.y, base = this.pct ? (first.raw ?? first.c) : first.y; const ch = val - base, pc = base ? ch / base * 100 : 0;
    const cls = ch >= 0 ? 'f-up' : 'f-down'; const span = s.pts[s.pts.length - 1].x - s.pts[0].x;
    const when = i != null ? tipDate(p.x, span) : (this.st.range === '1D' ? 'Today' : 'Past ' + ({ '1W': 'week', '5D': '5 days', '1M': 'month', '3M': '3 months', '6M': '6 months', 'YTD': 'year to date', '1Y': 'year', '2Y': '2 years', '5Y': '5 years', '10Y': '10 years', 'MAX': 'all time', 'ALL': 'all time' }[this.st.range] || this.st.range));
    if (!this.hv) { this.head.innerHTML = `<div><div class="f-ch-sym"></div><div class="f-ch-px"></div></div><div class="f-ch-chg" style="text-align:right"></div>`; this.hv = this.head.querySelector('.f-ch-px'); this.hs = this.head.querySelector('.f-ch-sym'); this.hc = this.head.querySelector('.f-ch-chg'); }
    this.hs.textContent = this.sym + (this.pct ? ' vs ' + this.data.series.slice(1).map(x => x.name).join(', ') : '');
    const o = { format: this.currency ? 'currency' : 'number', currency: this.currency || 'USD', decimals: 2, countUp: false };
    if (i != null) { cancelAnimationFrame(this.hv.__raf); this.hv.__v = val; this.hv.textContent = fmt(val, o.format, o); } else rollTo(this.hv, val, o);
    this.hc.innerHTML = `<span class="${cls}">${esc(fmt(ch, 'number', { decimals: 2, signed: true }))} (${esc(fmt(pc, 'percent', { signed: true }))})</span><small>${esc(when)}</small>`;
  }
  updateLegend(i) {
    const want = this.hasAttribute('legend') ? flag(this, 'legend') : (this.type === 'donut' || (this.data && this.data.series.length > 1));
    this.lg.hidden = !want || !this.data; if (this.lg.hidden) return; const P = this.palette();
    let items;
    if (this.type === 'donut') { const d = this.target && this.target.donut; items = d ? d.slices.map(s => ({ name: s.label, color: s.color, value: Math.round(s.value / d.total * 100) + '%' })) : []; }
    else { const ser = this.visibleSeries(); items = ser.map((s, si) => { const p = s.pts[i ?? s.pts.length - 1]; return { name: s.name, color: this.sym && !this.pct ? (si ? P.series[si] : P.ok) : P.series[si % P.series.length], value: p ? this.yfmt(p.y) : '' }; }); }
    this.lg.items = items; this.emit('legend', items);
  }
  /* ---------- interaction: scrub, tap, pinch ---------- */
  pdown(e) {
    if (this.type === 'spark' || !this.cur) return;
    this.ptrs.set(e.pointerId, { x: e.clientX, y: e.clientY });
    if (this.ptrs.size === 2 && this.type !== 'donut' && (this.cur.n || 0) > 8) { this.endScrub(); const [p1, p2] = [...this.ptrs.values()]; const r = this.cv.getBoundingClientRect(); const sc = this.cur; const i0 = sc.i0, i1 = sc.i1; const cx = (p1.x + p2.x) / 2 - r.left; this.pinch = { d0: Math.hypot(p1.x - p2.x, p1.y - p2.y) || 1, i0, i1, ci: i0 + clamp((cx - sc.pad.l) / sc.PW, 0, 1) * (i1 - i0), fx: clamp((cx - sc.pad.l) / sc.PW, 0, 1) }; try { this.cv.setPointerCapture(e.pointerId); } catch (x) {} return; }
    if (this.type === 'donut') { this.tapDonut(e); return; }
    this.press = { x: e.clientX, y: e.clientY, id: e.pointerId };
    clearTimeout(this.pt); this.pt = setTimeout(() => { if (this.press && !this.scrubbing) this.beginScrub(e); }, 170);
  }
  pmove(e) {
    if (this.ptrs.has(e.pointerId)) this.ptrs.set(e.pointerId, { x: e.clientX, y: e.clientY });
    if (this.pinch && this.ptrs.size === 2) {
      const [p1, p2] = [...this.ptrs.values()]; const d = Math.hypot(p1.x - p2.x, p1.y - p2.y) || 1; const n = this.cur.n;
      const span = clamp((this.pinch.i1 - this.pinch.i0) * this.pinch.d0 / d, 6, n - 1); let i0 = this.pinch.ci - span * this.pinch.fx; i0 = clamp(i0, 0, n - 1 - span);
      this.zoom = span >= n - 1.5 ? null : { i0, i1: i0 + span }; this.zb.hidden = !this.zoom; this.relayout(false); return;
    }
    if (e.pointerType === 'mouse' && !this.press && this.type !== 'donut') { this.moveScrub(e); return; }
    if (!this.press || e.pointerId !== this.press.id) return;
    const dx = e.clientX - this.press.x, dy = e.clientY - this.press.y;
    if (!this.scrubbing) { if (Math.abs(dx) > 6 && Math.abs(dx) > Math.abs(dy)) this.beginScrub(e); else if (Math.abs(dy) > 8) { clearTimeout(this.pt); this.press = null; } return; }
    this.moveScrub(e);
  }
  pup(e) { this.ptrs.delete(e.pointerId); if (this.pinch && this.ptrs.size < 2) { this.pinch = null; if (this.zoom) haptic('tick'); } clearTimeout(this.pt); if (this.press && e.pointerId === this.press.id) { this.press = null; this.endScrub(); } }
  beginScrub(e) { this.scrubbing = true; try { this.cv.setPointerCapture(e.pointerId); } catch (x) {} this.moveScrub(e); }
  moveScrub(e) {
    const sc = this.cur; if (!sc || !sc.X) return; const r = this.cv.getBoundingClientRect(); const x = e.clientX - r.left;
    const band = sc.type === 'bar' || sc.type === 'candle';
    let i = band ? Math.floor(sc.i0 + (x - sc.pad.l) / sc.PW * (sc.i1 - sc.i0 + 1)) : Math.round(sc.i0 + (x - sc.pad.l) / sc.PW * (sc.i1 - sc.i0));
    const ser = this.visibleSeries(); const n = ser[0].pts.length; i = clamp(i, Math.max(0, sc.a), Math.min(n - 1, sc.b));
    if (i === this.scrubI) return;
    this.scrubI = i; this.scrub = true; haptic('tick');
    this.draw(); this.showTip(i, sc, ser); this.updateHead(i); this.updateLegend(i);
    this.emit('scrub', { index: i, point: ser[0].pts[i], series: ser.map(s => s.pts[i]) });
  }
  showTip(i, sc, ser) {
    const p = ser[0].pts[i]; const span = this.data.time ? ser[0].pts[ser[0].pts.length - 1].x - ser[0].pts[0].x : 0;
    const when = this.data.time ? tipDate(p.x, span) : String(p.label ?? i);
    let body;
    if (this.sym && !this.pct && sc.type !== 'candle') { this.tip.classList.remove('on'); return; }
    if (sc.type === 'candle') body = `O ${this.yfmt(p.o)}  H ${this.yfmt(p.h)}<br>L ${this.yfmt(p.l)}  C ${this.yfmt(p.c ?? p.y)}`;
    else body = ser.map(s => s.pts[i] ? (ser.length > 1 ? `${esc(s.name)} ` : '') + esc(this.yfmt(s.pts[i].y)) : '').filter(Boolean).join('<br>');
    this.tip.innerHTML = `<small>${esc(when)}</small>${body}`; this.tip.classList.add('on');
    const x = sc.X(i); const tw = this.tip.offsetWidth; const left = clamp(x - tw / 2, 0, sc.W - tw);
    this.tip.style.transform = `translate(${left}px, ${-4}px)`;
  }
  endScrub() { this.scrubbing = false; if (this.scrub == null) return; this.scrub = null; this.scrubI = null; this.tip.classList.remove('on'); this.draw(); this.updateHead(); this.updateLegend(); this.emit('scrub', null); }
  tapDonut(e) {
    const d = this.cur && this.cur.donut; if (!d) return; const r = this.cv.getBoundingClientRect(); const x = e.clientX - r.left - d.cx, y = e.clientY - r.top - d.cy; const dist = Math.hypot(x, y);
    let a = Math.atan2(y, x); if (a < -Math.PI / 2) a += Math.PI * 2;
    const i = dist >= d.ir - 6 && dist <= d.r + 8 ? d.slices.findIndex(s => a >= s.a0 - 0.02 && a <= s.a1 + 0.02) : -1;
    this.sel = i < 0 || this.sel === i ? null : i; haptic('tick'); this.draw();
    this.emit('select', this.sel == null ? null : { index: this.sel, label: d.slices[this.sel].label, value: d.slices[this.sel].value });
  }
  /* ---------- public API ---------- */
  set annotations(v) { this._ann = v; this.draw(); }
  setType(t) { this.st.type = t; this.tctl && this.tctl.set(t); this.relayout(true); }
  setRange(r) { this.st.range = String(r).toUpperCase(); this.rctl && this.rctl.set(this.st.range); if (this.sym) { this.savePrefs(); this.load(false); } else this.relayout(true); }
});

define('f-legend', class extends FEl {
  static get observedAttributes() { return ['items', 'for'] }
  init() { const f = this.a('for'); if (f) { const c = D.getElementById(f); if (c) c.addEventListener('legend', e => { this.items = e.detail; }); } }
  render() { if (this._items) return this.draw(this._items); const it = parseOptions(this.a('items')).map((o, i) => ({ name: o.value, color: o.label === o.value ? `var(--f-c${i % 6 + 1})` : /^#/.test(o.label) ? o.label : `var(--f-${o.label})` })); this.draw(it); }
  draw(items) { this.innerHTML = (items || []).map(x => `<span class="f-lg-i" style="--c:${esc(x.color)}"><i></i>${esc(x.name)}${x.value != null && x.value !== '' ? ` <b>${esc(x.value)}</b>` : ''}</span>`).join(''); }
  set items(v) { this._items = v; if (this.__ready) this.draw(v); }
});

/* ================================================= Film API + boot ================================================= */
const Film = {
  version: KIT_VERSION,
  store: createStore,
  get state() { return ensureStore(); },
  effect: fn => effect(fn), flush: flushStore,
  spring, tween, stagger, timeline, flip, count, shake, pulse, jelly, confetti, gesture,
  animate: (el, name, delay) => playAnim(el, name, delay),
  toast, dialog, alert: alertDlg, confirm: confirmDlg, prompt: promptDlg, sheet, select, date: datePicker,
  fmt, icon, haptic, ago,
  theme(name, scheme) { if (name) applyTheme(name, scheme || R.dataset.scheme); return { name: R.dataset.theme || 'film', scheme: R.dataset.scheme || 'dark' }; },
  get reduced() { return reduced; }, get visible() { return visible; },
  on,
  springs: Object.freeze(Object.fromEntries(Object.entries(SPRINGS).map(([k, v]) => [k, Object.freeze({ ms: v.ms, easing: v.easing })]))),
  /** Bind and animate HTML you inserted yourself (prefer `each` instead). */
  mount(el) { scan(el, EMPTY); setupAnims(el); flushStore(); return el; },
};
Object.defineProperty(window, 'Film', { value: Object.freeze(Film), writable: false, configurable: false });

function boot() {
  if (booted) return;
  parsing = false;
  for (const el of parsedQueue.splice(0)) el.__setup();
  const root = rootEl();
  ensureStore();
  try { scan(root, EMPTY); } catch (e) { reportError(e, 'scan'); }
  flushStore();
  booted = true;
  root.classList.remove('f-booting');
  hideLoader();
  try { setupAnims(root); } catch (e) { reportError(e, 'anim'); }
  const ready = () => nextFrame().then(() => fire('ready', { height: Math.ceil(R.scrollHeight), kit: KIT_VERSION }));
  (D.fonts && D.fonts.ready ? Promise.race([D.fonts.ready, wait(800)]) : Promise.resolve()).then(ready);
  setTimeout(() => runRefresh(refreshFns, 'open'), 0);
  R.classList.toggle('f-paused', !visible);
}
if (BOOT.theme) applyTheme(BOOT.theme, BOOT.scheme);
if (D.readyState === 'loading') D.addEventListener('DOMContentLoaded', boot); else queueMicrotask(boot);
})();
