/*
 * Fitz sandbox controller (page side).
 *
 * Kotlin calls FitzRunner.run(id); the request JSON is pulled from FitzBridge.input(id) to avoid escaping
 * large payloads through evaluateJavascript. Code executes inside Web Workers (worker.js) so that a runaway
 * loop can be killed with worker.terminate() without blocking this page or other WebViews:
 *   - JavaScript: a fresh worker per run, always terminated afterwards;
 *   - Python: one long-lived worker holding Pyodide, terminated (and reloaded next time) only on timeout/cancel.
 * Results go back through FitzBridge.result(id, json); Python runtime status through FitzBridge.status().
 */
'use strict';
(function () {
  const B = window.FitzBridge;
  const OUT_LIMIT = 200000; // chars per stream

  let workerUrl = null;
  let py = null; // the Pyodide worker
  const runs = new Map(); // id -> run record

  async function workerSource() {
    if (!workerUrl) {
      const r = await fetch('worker.js', { cache: 'no-store' });
      if (!r.ok) throw new Error('worker.js: HTTP ' + r.status);
      workerUrl = URL.createObjectURL(new Blob([await r.text()], { type: 'text/javascript' }));
    }
    return workerUrl;
  }

  function makeWorker(url) {
    const w = new Worker(url);
    w.onmessage = (ev) => onWorkerMessage(w, ev.data || {});
    w.onerror = (ev) => {
      if (ev && ev.preventDefault) ev.preventDefault();
      failWorker(w, 'Worker error: ' + ((ev && ev.message) || 'unknown'));
    };
    return w;
  }

  function append(rec, stream, text) {
    const cur = rec[stream];
    if (cur.length >= OUT_LIMIT) {
      if (!rec[stream + 'Cut']) {
        rec[stream + 'Cut'] = true;
        rec[stream] += '\n… [output truncated]\n';
      }
      return;
    }
    rec[stream] = cur + String(text).slice(0, OUT_LIMIT - cur.length);
  }

  function onWorkerMessage(w, m) {
    switch (m.type) {
      case 'status':
        B.status(String(m.status || ''), String(m.message || ''));
        break;
      case 'started': {
        const rec = runs.get(m.id);
        if (rec) {
          clearTimeout(rec.timer);
          rec.timer = setTimeout(() => timeout(m.id, false), rec.timeoutMs);
        }
        break;
      }
      case 'out': {
        const rec = runs.get(m.id);
        if (rec) append(rec, m.stream === 'stderr' ? 'stderr' : 'stdout', m.text);
        break;
      }
      case 'result':
        finish(m.id, m);
        break;
    }
  }

  function finish(id, res) {
    const rec = runs.get(id);
    if (!rec) return;
    runs.delete(id);
    clearTimeout(rec.timer);
    if (rec.lang !== 'python' && rec.worker) rec.worker.terminate();
    let stderr = rec.stderr;
    if (res.error && stderr.indexOf(res.error) < 0) stderr += (stderr && !stderr.endsWith('\n') ? '\n' : '') + res.error;
    B.result(id, JSON.stringify({
      ok: !!res.ok,
      stdout: rec.stdout,
      stderr: stderr,
      result: res.result == null ? null : String(res.result),
      images: res.images || [],
      files: res.files || {},
      deleted: res.deleted || [],
      timedOut: !!res.timedOut,
    }));
  }

  function killWorker(w) {
    try { w.terminate(); } catch (e) { /* ignore */ }
    if (w === py) {
      py = null;
      B.status('unloaded', '');
    }
  }

  function failWorker(w, message) {
    for (const [id, rec] of Array.from(runs.entries())) {
      if (rec.worker === w) finish(id, { ok: false, error: message });
    }
    killWorker(w);
  }

  function timeout(id, loading) {
    const rec = runs.get(id);
    if (!rec) return;
    const w = rec.worker;
    finish(id, {
      ok: false,
      timedOut: true,
      error: loading
        ? 'Timed out while loading the Python runtime (slow or no network?)'
        : 'Timed out after ' + Math.round(rec.timeoutMs / 1000) + ' s; execution was stopped.',
    });
    if (w) killWorker(w);
  }

  async function run(id) {
    let req;
    try {
      req = JSON.parse(B.input(id));
    } catch (e) {
      B.result(id, JSON.stringify({ ok: false, stdout: '', stderr: 'Bad sandbox request: ' + e, images: [], files: {}, deleted: [] }));
      return;
    }
    const rec = { id: id, lang: req.lang, stdout: '', stderr: '', timeoutMs: req.timeoutMs || 30000, worker: null, timer: null };
    runs.set(id, rec);
    try {
      const url = await workerSource();
      if (req.lang === 'python') {
        if (!py) py = makeWorker(url);
        rec.worker = py;
        // Until the worker reports 'started', the budget covers downloading/initialising Pyodide.
        rec.timer = setTimeout(() => timeout(id, true), req.loadTimeoutMs || 240000);
      } else {
        rec.worker = makeWorker(url);
        rec.timer = setTimeout(() => timeout(id, false), rec.timeoutMs + 5000);
      }
      rec.worker.postMessage({
        type: 'run', id: id, lang: req.lang, code: req.code, files: req.files || {}, indexURL: req.indexURL,
      });
    } catch (e) {
      finish(id, { ok: false, error: 'Sandbox error: ' + (e && e.message ? e.message : e) });
    }
  }

  function cancel(id) {
    const rec = runs.get(id);
    if (!rec) return;
    const w = rec.worker;
    finish(id, { ok: false, error: 'Cancelled' });
    if (w) killWorker(w);
  }

  window.FitzRunner = { run: run, cancel: cancel };
  B.ready();
})();
