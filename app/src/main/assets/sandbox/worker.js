/*
 * Fitz sandbox worker. Runs one request at a time (messages are chained).
 *
 * in : {type:'run', id, lang:'js'|'python', code, files:{relPath: base64}, indexURL}
 * out: {type:'status', status:'loading'|'ready'|'error', message}
 *      {type:'started', id}                      — user code is about to run (execution timeout starts now)
 *      {type:'out', id, stream:'stdout'|'stderr', text}
 *      {type:'result', id, ok, result, images:[base64 png], files:{relPath: base64}, deleted:[relPath], error}
 *
 * Files: the conversation's workspace is mirrored in. Python sees it at /work (the cwd); JavaScript gets an
 * `fs` object (readFile, readBytes, writeFile, readJson, writeJson, exists, list, remove). New or changed files
 * are sent back and written to the workspace by the app.
 */
'use strict';

const OUT_FILES_LIMIT = 20 * 1024 * 1024;
let current = null;
let chain = Promise.resolve();
let pyodide = null;
let pyLoading = null;

function post(m) { self.postMessage(m); }
function out(stream, text) { if (current) post({ type: 'out', id: current, stream: stream, text: String(text) }); }

function errText(e) {
  if (e == null) return 'Unknown error';
  if (e.constructor && e.constructor.name === 'PythonError') return String(e.message).trim();
  if (e.stack && e.message) {
    const head = (e.name || 'Error') + ': ' + e.message;
    // Point at the user's code: AsyncFunction bodies start 2 lines into the generated source.
    const m = /<anonymous>:(\d+):(\d+)/.exec(String(e.stack));
    return m ? head + '\n    at line ' + Math.max(1, Number(m[1]) - 2) + ', column ' + m[2] : head;
  }
  return String(e && e.message ? e.message : e);
}

// ---- bytes / base64 ------------------------------------------------------------------------------------

function b64ToBytes(b64) {
  const bin = atob(b64);
  const a = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) a[i] = bin.charCodeAt(i);
  return a;
}

function bytesToB64(bytes) {
  let s = '';
  const CH = 0x8000;
  for (let i = 0; i < bytes.length; i += CH) s += String.fromCharCode.apply(null, bytes.subarray(i, i + CH));
  return btoa(s);
}

function sameBytes(a, b) {
  if (a.length !== b.length) return false;
  for (let i = 0; i < a.length; i++) if (a[i] !== b[i]) return false;
  return true;
}

function diffFiles(inputs, current) {
  const files = {};
  let total = 0;
  for (const [rel, bytes] of current) {
    const prev = inputs.get(rel);
    if (prev && sameBytes(prev, bytes)) continue;
    total += bytes.length;
    if (total > OUT_FILES_LIMIT) {
      out('stderr', '[workspace] output files over 20 MB; ' + rel + ' and later files were not saved\n');
      break;
    }
    files[rel] = bytesToB64(bytes);
  }
  const deleted = Array.from(inputs.keys()).filter((k) => !current.has(k));
  return { files: files, deleted: deleted };
}

// ---- message loop ------------------------------------------------------------------------------------------

self.onmessage = (ev) => {
  const m = ev.data || {};
  if (m.type !== 'run') return;
  chain = chain.then(() => handleRun(m)).catch(() => {});
};

self.addEventListener('unhandledrejection', (ev) => {
  out('stderr', 'Unhandled promise rejection: ' + errText(ev.reason) + '\n');
  if (ev.preventDefault) ev.preventDefault();
});

async function handleRun(m) {
  current = m.id;
  try {
    const r = m.lang === 'python' ? await runPython(m) : await runJs(m);
    post(Object.assign({ type: 'result', id: m.id }, r));
  } catch (e) {
    post({ type: 'result', id: m.id, ok: false, error: errText(e) });
  } finally {
    current = null;
  }
}

// ---- JavaScript --------------------------------------------------------------------------------------------

function fmt(v) {
  if (typeof v === 'string') return v;
  if (v instanceof Error) return errText(v);
  if (v === undefined) return 'undefined';
  if (typeof v === 'function') return '[Function ' + (v.name || 'anonymous') + ']';
  try {
    return JSON.stringify(v, (k, x) => (typeof x === 'bigint' ? x.toString() + 'n' : x instanceof Map ? Object.fromEntries(x) : x instanceof Set ? Array.from(x) : x), 2);
  } catch (e) {
    return String(v);
  }
}

function makeConsole() {
  const line = (args) => Array.prototype.map.call(args, fmt).join(' ') + '\n';
  return {
    log: function () { out('stdout', line(arguments)); },
    info: function () { out('stdout', line(arguments)); },
    debug: function () { out('stdout', line(arguments)); },
    warn: function () { out('stderr', line(arguments)); },
    error: function () { out('stderr', line(arguments)); },
    table: function (d) { out('stdout', fmt(d) + '\n'); },
    dir: function (d) { out('stdout', fmt(d) + '\n'); },
    assert: function (c) { if (!c) out('stderr', 'Assertion failed: ' + line(Array.prototype.slice.call(arguments, 1))); },
    time: function () {}, timeEnd: function () {}, trace: function () {}, group: function () {}, groupEnd: function () {},
  };
}

async function runJs(m) {
  const inputs = new Map();
  const vfs = new Map();
  for (const [p, b64] of Object.entries(m.files || {})) {
    const b = b64ToBytes(b64);
    inputs.set(p, b);
    vfs.set(p, b);
  }
  const enc = new TextEncoder();
  const dec = new TextDecoder();
  const norm = (p) => String(p).replace(/^\.?\/+/, '').replace(/^work\//, '');
  const get = (p) => {
    const b = vfs.get(norm(p));
    if (!b) throw new Error('No such file: ' + p);
    return b;
  };
  const fs = {
    readFile: (p) => dec.decode(get(p)),
    readBytes: (p) => get(p).slice(),
    readJson: (p) => JSON.parse(dec.decode(get(p))),
    writeFile: (p, data) => {
      const bytes = typeof data === 'string' ? enc.encode(data)
        : data instanceof Uint8Array ? data
          : data instanceof ArrayBuffer ? new Uint8Array(data)
            : enc.encode(String(data));
      vfs.set(norm(p), bytes);
    },
    writeJson: (p, v) => vfs.set(norm(p), enc.encode(JSON.stringify(v, null, 2))),
    exists: (p) => vfs.has(norm(p)),
    list: () => Array.from(vfs.keys()).sort(),
    remove: (p) => vfs.delete(norm(p)),
  };
  const con = makeConsole();
  self.console = con; // libraries logging via the global console are captured too

  const AsyncFunction = Object.getPrototypeOf(async function () {}).constructor;
  let fn;
  try {
    // Expression first, so `1 + 2` or `data.map(...)` yields a result like a REPL.
    fn = new AsyncFunction('fs', 'console', 'return (' + m.code + '\n);');
  } catch (_) {
    fn = new AsyncFunction('fs', 'console', m.code); // SyntaxError here propagates to handleRun
  }
  post({ type: 'started', id: m.id });
  let ok = true;
  let result = null;
  let error = null;
  try {
    const v = await fn(fs, con);
    if (v !== undefined) result = typeof v === 'string' ? v : fmt(v);
  } catch (e) {
    ok = false;
    error = errText(e);
  }
  if (result && result.length > 100000) result = result.slice(0, 100000) + '… [truncated]';
  const d = diffFiles(inputs, vfs);
  return { ok: ok, result: result, images: [], files: d.files, deleted: d.deleted, error: error };
}

// ---- Python (Pyodide) --------------------------------------------------------------------------------------

const PY_SETUP = [
  'import os, sys, warnings',
  "os.environ['MPLBACKEND'] = 'AGG'",
  "warnings.filterwarnings('ignore', message='.*non-interactive.*')",
  "warnings.filterwarnings('ignore', message='Matplotlib is currently using agg.*')",
  "os.makedirs('/work', exist_ok=True)",
  'def __fitz_figures():',
  "    if 'matplotlib.pyplot' not in sys.modules:",
  '        return []',
  '    import io, base64',
  "    plt = sys.modules['matplotlib.pyplot']",
  '    out = []',
  '    for n in plt.get_fignums():',
  '        buf = io.BytesIO()',
  "        plt.figure(n).savefig(buf, format='png', dpi=110, bbox_inches='tight')",
  "        out.append(base64.b64encode(buf.getvalue()).decode('ascii'))",
  "    plt.close('all')",
  '    return out',
].join('\n');

async function loadPy(indexURL) {
  if (pyodide) return pyodide;
  if (!pyLoading) {
    pyLoading = (async () => {
      post({ type: 'status', status: 'loading' });
      try {
        importScripts(indexURL + 'pyodide.js');
        const p = await self.loadPyodide({ indexURL: indexURL, env: { HOME: '/home/pyodide', MPLBACKEND: 'AGG' } });
        p.setStdout({ batched: (s) => out('stdout', s + '\n') });
        p.setStderr({ batched: (s) => out('stderr', s + '\n') });
        p.runPython(PY_SETUP);
        pyodide = p;
        post({ type: 'status', status: 'ready' });
        return p;
      } catch (e) {
        pyLoading = null;
        post({ type: 'status', status: 'error', message: errText(e) });
        throw new Error('Could not load the Python runtime: ' + errText(e));
      }
    })();
  }
  return pyLoading;
}

function mkdirp(FS, dir) {
  let cur = '';
  for (const part of dir.split('/').filter(Boolean)) {
    cur += '/' + part;
    try { FS.mkdir(cur); } catch (e) { /* exists */ }
  }
}

function rmrf(FS, path, keepRoot) {
  let st;
  try { st = FS.stat(path); } catch (e) { return; }
  if (FS.isDir(st.mode)) {
    for (const n of FS.readdir(path)) if (n !== '.' && n !== '..') rmrf(FS, path + '/' + n, false);
    if (!keepRoot) FS.rmdir(path);
  } else {
    FS.unlink(path);
  }
}

function walk(FS, dir, rel, acc) {
  for (const n of FS.readdir(dir)) {
    if (n === '.' || n === '..' || n === '__pycache__') continue;
    const full = dir + '/' + n;
    const r = rel ? rel + '/' + n : n;
    const st = FS.stat(full);
    if (FS.isDir(st.mode)) walk(FS, full, r, acc);
    else if (FS.isFile(st.mode)) acc.set(r, FS.readFile(full));
  }
}

function pyToString(py, v) {
  if (v === undefined || v === null) return null;
  if (v instanceof py.ffi.PyProxy) {
    try { return v.toString(); } finally { v.destroy(); }
  }
  return typeof v === 'string' ? v : String(v);
}

async function runPython(m) {
  const py = await loadPy(m.indexURL);
  const FS = py.FS;

  // Mirror the workspace into /work.
  mkdirp(FS, '/work');
  rmrf(FS, '/work', true);
  const inputs = new Map();
  for (const [rel, b64] of Object.entries(m.files || {})) {
    const bytes = b64ToBytes(b64);
    const full = '/work/' + rel;
    mkdirp(FS, full.substring(0, full.lastIndexOf('/')));
    FS.writeFile(full, bytes);
    inputs.set(rel, bytes);
  }
  py.runPython("import os, sys\nos.chdir('/work')\nif '/work' not in sys.path: sys.path.insert(0, '/work')");

  // Fetch any packages the code imports (numpy, pandas, matplotlib …); downloads are cached by the app.
  try {
    await py.loadPackagesFromImports(m.code, {
      messageCallback: () => {},
      errorCallback: (s) => out('stderr', s + '\n'),
    });
  } catch (e) {
    out('stderr', 'Package install failed: ' + errText(e) + '\n');
  }

  post({ type: 'started', id: m.id });
  let ok = true;
  let result = null;
  let error = null;
  try {
    result = pyToString(py, await py.runPythonAsync(m.code));
  } catch (e) {
    ok = false;
    error = errText(e);
  }

  let images = [];
  try {
    const fn = py.globals.get('__fitz_figures');
    const figs = fn();
    images = figs.toJs();
    figs.destroy();
    fn.destroy();
  } catch (e) {
    out('stderr', 'Figure export failed: ' + errText(e) + '\n');
  }

  const now = new Map();
  try { walk(FS, '/work', '', now); } catch (e) { /* /work removed by the code */ }
  const d = diffFiles(inputs, now);
  if (result && result.length > 100000) result = result.slice(0, 100000) + '… [truncated]';
  return { ok: ok, result: result, images: images, files: d.files, deleted: d.deleted, error: error };
}
