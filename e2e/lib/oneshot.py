"""Runs inside an E2E client container: one HTTP request described as JSON on
stdin, response as JSON on stdout. Lets a suite send requests from that
container's own IP address. Duplicate header names are sent as given."""
import base64
import http.client
import json
import sys
import urllib.parse

spec = json.load(sys.stdin)
u = urllib.parse.urlsplit(spec["base"])
conn = http.client.HTTPConnection(u.hostname, u.port or 80, timeout=spec.get("timeout", 60))
pairs = [tuple(p) for p in spec.get("headers") or []]
data = None
if spec.get("body") is not None:
    data = json.dumps(spec["body"]).encode()
    if not any(k.lower() == "content-type" for k, _ in pairs):
        pairs.append(("Content-Type", "application/json"))
if spec.get("token"):
    pairs.append(("Authorization", "Bearer " + spec["token"]))
conn.putrequest(spec["method"], spec["path"], skip_accept_encoding=True)
for k, v in pairs:
    conn.putheader(k, v)
if data is not None:
    conn.putheader("Content-Length", str(len(data)))
conn.endheaders()
if data is not None:
    conn.send(data)
r = conn.getresponse()
print(json.dumps({"status": r.status, "headers": r.getheaders(), "body": base64.b64encode(r.read()).decode()}))
