package io.github.rulermaster1.fitz.overlay.studio

import android.webkit.WebView
import io.github.rulermaster1.fitz.applet.AppletEditor
import io.github.rulermaster1.fitz.data.AppJson
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

/** A rect in CSS px (= dp) relative to the applet WebView's top-left. */
internal data class CssRect(val x: Float, val y: Float, val w: Float, val h: Float)

/** What the picker reports for one element. */
internal data class PickInfo(
    val selector: String,
    val tag: String,
    val label: String,
    val attrs: Map<String, String>,
    val html: String,
    val text: String,
    val rect: CssRect,
) {
    /** Chip / outline text: `f-chart · Price chart`. */
    val chip: String get() = if (label.isBlank()) tag else "$tag · $label"
    fun toPicked(n: Int) = AppletEditor.Picked(n, selector, tag, label, attrs, html, text)
}

/**
 * Element picker injected into the applet WebView (host-side; applets never see a bridge for it). Pointer tracking
 * and drawing stay in Compose; the page only answers "what is under (x, y)" and "where are these selectors now".
 */
internal object StudioPicker {
    private const val NS = "__fitzStudioPick"

    private val SCRIPT = """
(function(){
if (window.$NS) return;
const LAYOUT = new Set(['F-STACK','F-ROW','F-GRID','F-SPLIT','F-SCROLL','F-SPACER','F-DIVIDER','F-PAGER']);
const root = () => document.getElementById('f-root');
function meaningful(el){
  const r = root(); if (!r || !el || !r.contains(el) || el === r) return null;
  for (let p = el; p && p !== r; p = p.parentElement) {
    if (p.tagName && p.tagName.startsWith('F-') && !LAYOUT.has(p.tagName)) return p;
  }
  let n = el;
  while (n && n !== r) { const b = n.getBoundingClientRect(); if (b.width >= 8 && b.height >= 8) return n; n = n.parentElement; }
  return null;
}
function path(el){
  const r = root(); const parts = [];
  for (let n = el; n && n !== r; n = n.parentElement) {
    let s = n.tagName.toLowerCase();
    if (n.id) { parts.unshift(s + '#' + CSS.escape(n.id)); return parts.join(' > '); }
    const p = n.parentElement;
    if (p) { const same = Array.prototype.filter.call(p.children, c => c.tagName === n.tagName); if (same.length > 1) s += ':nth-of-type(' + (same.indexOf(n) + 1) + ')'; }
    parts.unshift(s);
  }
  return '#f-root > ' + parts.join(' > ');
}
const KEYS = ['title','label','text','sub','heading','name','placeholder','aria-label','alt'];
function label(el){
  if (el.tagName === 'F-CHART') { const src = el.getAttribute('source'); const d = el.getAttribute('data'); return src || d || 'Chart'; }
  for (const k of KEYS) { const v = el.getAttribute && el.getAttribute(k); if (v && !/^\{.*\}$/.test(v.trim())) return v.trim().slice(0, 40); }
  const t = (el.innerText || el.textContent || '').trim().split('\n').map(s => s.trim()).filter(Boolean)[0] || '';
  return t.slice(0, 40);
}
function info(el){
  const b = el.getBoundingClientRect(); const attrs = {};
  for (const a of Array.from(el.attributes || []).slice(0, 14)) { if (a.name === 'class' && !a.value) continue; attrs[a.name] = String(a.value).slice(0, 100); }
  let html = el.outerHTML || '';
  if (html.length > 600) html = html.slice(0, 597) + '...';
  return { sel: path(el), tag: el.tagName.toLowerCase(), label: label(el), attrs, html,
    text: (el.innerText || '').trim().replace(/\s+/g, ' ').slice(0, 200), x: b.left, y: b.top, w: b.width, h: b.height };
}
function at(x, y){
  const els = document.elementsFromPoint(x, y) || [];
  for (const e of els) { const m = meaningful(e); if (m) return m; }
  return null;
}
Object.defineProperty(window, '$NS', { configurable: false, writable: false, value: Object.freeze({
  hover(x, y){ const m = at(x, y); return m ? info(m) : null; },
  parent(sel){ let e = null; try { e = document.querySelector(sel); } catch (_) {} if (!e) return null; const p = meaningful(e.parentElement); return p ? info(p) : null; },
  rects(sels){ return sels.map(s => { let e = null; try { e = document.querySelector(s); } catch (_) {} if (!e) return null; const b = e.getBoundingClientRect(); return [b.left, b.top, b.width, b.height]; }); },
})});
})();
"""

    private suspend fun eval(web: WebView, expr: String): String? = suspendCancellableCoroutine { cont ->
        runCatching {
            web.evaluateJavascript("$SCRIPT;(function(){try{return $expr}catch(e){return null}})()") { r -> if (cont.isActive) cont.resume(r) }
        }.onFailure { if (cont.isActive) cont.resume(null) }
    }

    suspend fun hover(web: WebView, xCss: Float, yCss: Float): PickInfo? =
        parse(eval(web, "window.$NS.hover($xCss, $yCss)"))

    suspend fun parent(web: WebView, selector: String): PickInfo? =
        parse(eval(web, "window.$NS.parent(${JSONObject.quote(selector)})"))

    suspend fun rects(web: WebView, selectors: List<String>): List<CssRect?> {
        if (selectors.isEmpty()) return emptyList()
        val arr = selectors.joinToString(",", "[", "]") { JSONObject.quote(it) }
        val raw = eval(web, "window.$NS.rects($arr)") ?: return selectors.map { null }
        val el = runCatching { AppJson.parseToJsonElement(raw) }.getOrNull() as? JsonArray ?: return selectors.map { null }
        return el.map { e ->
            val a = e as? JsonArray ?: return@map null
            val n = a.map { (it as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: 0f }
            if (n.size == 4) CssRect(n[0], n[1], n[2], n[3]) else null
        }
    }

    private fun parse(raw: String?): PickInfo? {
        if (raw == null || raw == "null") return null
        val o = runCatching { AppJson.parseToJsonElement(raw) }.getOrNull() as? JsonObject ?: return null
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        fun f(k: String) = (o[k] as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: 0f
        val attrs = (o["attrs"] as? JsonObject)?.mapValues { (_, v: JsonElement) -> if (v is JsonNull) "" else (v as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty()
        return PickInfo(s("sel"), s("tag"), s("label"), attrs, s("html"), s("text"), CssRect(f("x"), f("y"), f("w"), f("h")))
    }
}
