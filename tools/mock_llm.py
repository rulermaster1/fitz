#!/usr/bin/env python3
"""Scripted OpenAI-compatible mock for testing Fitz's agent loop on an emulator without a real API key.

Point Fitz's "Custom (OpenAI-compatible)" provider at http://10.0.2.2:8765/v1 (emulator → host).
Each run: set_plan → open_app(Clock) → get_screen → finish (quoting what it saw).
Messages that contain "chat" get a plain streamed answer with no tools. Requests are logged to stderr.
"""
import json, sys, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SAMPLE = __import__("os").path.join(__import__("os").path.dirname(__file__), "..", "app/src/main/assets/film/samples/portfolio.html")
PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8765


def script(messages):
    last_user = max((i for i, m in enumerate(messages) if m.get("role") == "user"), default=0)
    user_text = messages[last_user].get("content")
    if isinstance(user_text, list):
        user_text = " ".join(p.get("text", "") for p in user_text if p.get("type") == "text")
    user_text = (user_text or "").lower()
    tool_msgs = [m for m in messages[last_user:] if m.get("role") == "tool"]
    if "chat" in user_text:
        return {"text": "Hello from the mock model. **Markdown** works, and so does `code`.\n\n- one\n- two"}
    step = len(tool_msgs)
    if "applet" in user_text:
        if step == 0:
            html = open(SAMPLE).read()
            return {"tool": ("make_applet", {"html": html, "description": "Portfolio with a switchable chart", "theme": "ledger"})}
        return {"tool": ("finish", {"answer": "Built a **Portfolio** applet. Switch chart type and range right in the card.", "quick_replies": ["Keep it"]})}
    if step == 0:
        return {"tool": ("set_plan", {"tasks": [{"title": "Open Clock", "kind": "SCREEN"}, {"title": "Read the screen", "kind": "SCREEN"}, {"title": "Report back", "kind": "THINK"}]})}
    if step == 1:
        return {"tool": ("open_app", {"name": "Clock"})}
    if step == 2:
        return {"tool": ("get_screen", {})}
    seen = str(tool_msgs[-1].get("content", ""))[:300].replace("\n", " ")
    return {"tool": ("finish", {"answer": f"Opened **Clock** and read the screen.\n\nFirst elements: `{seen[:160]}`", "quick_replies": ["Set a timer", "Thanks"]})}


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def _json(self, code, obj):
        b = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(b)))
        self.end_headers()
        self.wfile.write(b)

    def do_GET(self):
        if self.path.rstrip("/").endswith("/models"):
            return self._json(200, {"object": "list", "data": [{"id": "mock-agent", "object": "model"}]})
        self._json(404, {"error": {"message": "not found"}})

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or b"{}")
        msgs = body.get("messages", [])
        plan = script(msgs)
        print(f"[mock] {len(msgs)} msgs, tools={len(body.get('tools', []))} -> {plan.get('tool', ('text',))[0]}", file=sys.stderr, flush=True)
        stream = body.get("stream", False)
        cid = f"chatcmpl-{int(time.time()*1000)}"
        if "text" in plan:
            delta_list = [{"role": "assistant", "content": w + " "} for w in plan["text"].split(" ")]
            finish = "stop"
        else:
            name, args = plan["tool"]
            delta_list = [{"role": "assistant", "content": None, "tool_calls": [{"index": 0, "id": f"call_{cid}", "type": "function", "function": {"name": name, "arguments": json.dumps(args)}}]}]
            finish = "tool_calls"
        if not stream:
            msg = {"role": "assistant", "content": "".join(d.get("content") or "" for d in delta_list) or None}
            if finish == "tool_calls":
                msg["tool_calls"] = delta_list[0]["tool_calls"]
            return self._json(200, {"id": cid, "object": "chat.completion", "choices": [{"index": 0, "message": msg, "finish_reason": finish}], "usage": {"prompt_tokens": 100, "completion_tokens": 20}})
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.end_headers()
        for d in delta_list:
            chunk = {"id": cid, "object": "chat.completion.chunk", "choices": [{"index": 0, "delta": d, "finish_reason": None}]}
            self.wfile.write(f"data: {json.dumps(chunk)}\n\n".encode()); self.wfile.flush(); time.sleep(0.04)
        end = {"id": cid, "object": "chat.completion.chunk", "choices": [{"index": 0, "delta": {}, "finish_reason": finish}], "usage": {"prompt_tokens": 100, "completion_tokens": 20}}
        self.wfile.write(f"data: {json.dumps(end)}\n\ndata: [DONE]\n\n".encode()); self.wfile.flush()


ThreadingHTTPServer(("0.0.0.0", PORT), H).serve_forever()
