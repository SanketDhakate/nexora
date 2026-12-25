"""Minimal HTTP service using the Infralio Python SDK (pip install infralio-sdk)."""
import json
import os
from http.server import BaseHTTPRequestHandler, HTTPServer

from infralio import Infralio

n = Infralio(os.environ["INFRALIO_API_KEY"], os.environ.get("INFRALIO_URL", "http://localhost:8080"))


class H(BaseHTTPRequestHandler):
    def do_GET(self):
        hits = int(n.cache.get("hits") or 0) + 1
        n.cache.set("hits", str(hits))
        body = json.dumps({"hits": hits}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


if __name__ == "__main__":
    HTTPServer(("", int(os.environ.get("PORT", "3000"))), H).serve_forever()
