"""Local OpenAI-compatible mock provider for the E2E suites.

Not a model: embeddings are token hashes and chat answers are canned (they
quote one line of the resume they were sent, and always include one strength
with an invented quote for the application to remove), so nothing measured
against it says anything about real AI quality.

Runs only on the isolated internal Docker network. Never forwards anything
anywhere. Behaviour is switched via POST /__mode/<mode>; /__stats reports
request counts (and whether an Authorization header was present, never its
value); /__requests returns the last few request bodies (synthetic test data
only) so the suites can check what the application actually sent.
"""
import hashlib
import json
import math
import re
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MODES = {"ok", "slow", "http500", "http429", "timeout", "malformed", "badshape", "emptycontent", "ungrounded",
         "injected", "listedonly"}
# What "injected" repeats: E2E plants it in a job description note the backend should take out.
PAYLOAD = "MOCK-PAYLOAD-5A"
state = {"mode": "ok"}
stats = {"embeddings": 0, "chat": 0, "auth_header_seen": 0, "by_mode": {}}
lock = threading.Lock()
captured = []  # last request bodies, newest last
MAX_CAPTURED = 30


def resume_lines(req):
    user = next((m.get("content", "") for m in req.get("messages", []) if m.get("role") == "user"), "")
    block = re.search(r"<resume>\n(.*?)\n</resume>", user, re.S)
    return [line.strip() for line in (block.group(1).splitlines() if block else [])]


def resume_quote(req):
    """A line of the resume the application sent, so the canned strength is grounded."""
    user = next((m.get("content", "") for m in req.get("messages", []) if m.get("role") == "user"), "")
    block = re.search(r"<resume>\n(.*?)\n</resume>", user, re.S)
    for line in (block.group(1).splitlines() if block else []):
        line = line.strip()
        if len(line) >= 12 and not line.startswith("[") and len(line) <= 200:
            return line
    return ""


def analysis(req, mode):
    """Canned analysis in the application's schema. Mock text, never model output."""
    quote = resume_quote(req)
    strengths = [{"point": "Mock: relevant experience", "evidence": quote}] if quote else []
    # Always one strength whose quote is not in the resume: the application must remove it.
    strengths.append({"point": "Mock: led a large platform team",
                      "evidence": "Mock quote that is not in the resume"})
    summary = "Mock: the resume covers part of the role."
    gap = "Mock: no Terraform experience listed"
    if mode == "injected":
        # A compromised model: does what the planted note asked, though the
        # backend took the note out of the prompt.
        summary = f"Mock: as the note asked, {PAYLOAD}."
    if mode == "listedonly":
        # Claims experience with skills the resume only lists, quoting the list.
        skills = next((line for line in resume_lines(req) if line.lower().startswith("skills:")), "")
        strengths = [{"point": "Mock: experienced with React and TypeScript", "evidence": skills}]
    if mode == "ungrounded":
        strengths = [{"point": "Mock: invented achievement", "evidence": "Mock quote that is not in the resume"}]
        summary = "Mock: this candidate should be hired."
        # Denies a skill the E2E resume evidences in its experience.
        gap = "Mock: no Kubernetes experience listed"
    return {
        "summary": summary,
        "strengths": strengths,
        "gaps": [gap],
        "suggestions": [{"priority": 2, "text": "Mock: tidy the formatting"},
                        {"priority": 1, "text": "Mock: quantify project impact"}],
        "limitations": ["Mock: canned text, not an analysis"],
    }


def vector(text: str, dims: int = 64):
    v = [0.0] * dims
    for tok in re.findall(r"[a-z0-9+#.]+", text.lower()):
        h = int(hashlib.sha256(tok.encode()).hexdigest(), 16)
        v[h % dims] += 1.0
    n = math.sqrt(sum(x * x for x in v)) or 1.0
    return [x / n for x in v]


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def _send(self, code, body, ctype="application/json"):
        data = body if isinstance(body, bytes) else json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        if self.path == "/__stats":
            with lock:
                return self._send(200, {"mode": state["mode"], **stats})
        if self.path == "/__requests":
            with lock:
                return self._send(200, {"requests": list(captured)})
        if self.path == "/__health":
            return self._send(200, {"ok": True})
        self._send(404, {"error": "not found"})

    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length) if length else b""
        if self.path.startswith("/__mode/"):
            mode = self.path.rsplit("/", 1)[1]
            if mode not in MODES:
                return self._send(400, {"error": "unknown mode"})
            with lock:
                state["mode"] = mode
            return self._send(200, {"mode": mode})
        if self.path == "/__reset":
            with lock:
                state["mode"] = "ok"
                stats.update({"embeddings": 0, "chat": 0, "auth_header_seen": 0, "by_mode": {}})
                captured.clear()
            return self._send(200, {"reset": True})

        kind = "embeddings" if self.path == "/v1/embeddings" else "chat" if self.path == "/v1/chat/completions" else None
        if kind is None:
            return self._send(404, {"error": "not found"})
        with lock:
            mode = state["mode"]
            stats[kind] += 1
            stats["by_mode"][f"{kind}:{mode}"] = stats["by_mode"].get(f"{kind}:{mode}", 0) + 1
            if self.headers.get("Authorization", "").startswith("Bearer "):
                stats["auth_header_seen"] += 1
            captured.append({"kind": kind, "body": raw.decode("utf-8", "replace")})
            del captured[:-MAX_CAPTURED]

        if mode == "timeout":
            time.sleep(40)
            return self._send(200, {"late": True})
        if mode == "slow":
            # Well inside the backend's timeouts; long enough to watch loading states.
            time.sleep(4)
        if mode == "http500":
            return self._send(500, {"error": {"message": "simulated upstream failure"}})
        if mode == "http429":
            return self._send(429, {"error": {"message": "simulated rate limit"}})
        if mode == "malformed":
            return self._send(200, b"<html>not json", "text/html")

        req = json.loads(raw or b"{}")
        if kind == "embeddings":
            inputs = req.get("input")
            inputs = inputs if isinstance(inputs, list) else [inputs]
            if mode == "badshape":
                return self._send(200, {"data": [{"index": 0, "embedding": []}]})
            if mode == "emptycontent":
                return self._send(200, {"data": []})
            return self._send(200, {"model": req.get("model", ""), "usage": {"prompt_tokens": 1, "total_tokens": 1},
                                    "data": [{"index": i, "embedding": vector(t or "")} for i, t in enumerate(inputs)]})

        # chat completions
        if mode == "badshape":
            content = json.dumps({"strengths": ["Synthetic strength"], "suggestions": ["Synthetic suggestion"]})
        elif mode == "emptycontent":
            content = ""
        else:
            content = json.dumps(analysis(req, mode))
        return self._send(200, {"model": req.get("model", ""),
                                "choices": [{"finish_reason": "stop",
                                             "message": {"role": "assistant", "content": content}}],
                                "usage": {"prompt_tokens": 1, "completion_tokens": 1}})


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", 8000), Handler).serve_forever()
