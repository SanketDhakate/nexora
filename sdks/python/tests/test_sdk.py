import json
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer

from infralio import Infralio, InfralioError


class Mock:
    """Tiny mock data plane. `handler(req) -> (status, payload, headers)`; every request is recorded."""

    def __init__(self, handler):
        self.seen = []
        outer = self

        class H(BaseHTTPRequestHandler):
            def _do(self):
                n = int(self.headers.get("Content-Length") or 0)
                raw = self.rfile.read(n) if n else b""
                ctype = self.headers.get("Content-Type", "")
                req = {"method": self.command, "path": self.path, "headers": dict(self.headers), "raw": raw,
                       "json": json.loads(raw) if raw and "json" in ctype else None}
                outer.seen.append(req)
                status, payload, headers = handler(req, len(outer.seen))
                body = payload if isinstance(payload, bytes) else (json.dumps(payload).encode() if payload is not None else b"")
                self.send_response(status)
                for k, v in (headers or {}).items():
                    self.send_header(k, v)
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            do_GET = do_POST = do_PUT = do_DELETE = _do

            def log_message(self, *a):
                pass

        self.srv = HTTPServer(("127.0.0.1", 0), H)
        threading.Thread(target=self.srv.serve_forever, daemon=True).start()
        self.url = "http://127.0.0.1:%d" % self.srv.server_address[1]

    def close(self):
        self.srv.shutdown()
        self.srv.server_close()


class SdkTest(unittest.TestCase):
    def test_requires_key(self):
        with self.assertRaises(ValueError):
            Infralio(api_key="")

    def test_db_select_sends_auth_and_body(self):
        m = Mock(lambda r, n: (200, {"data": [{"id": 1}]}, {}))
        n = Infralio("nxk_t", m.url)
        res = n.db.select("users", filter={"a": 1}, limit=5)
        m.close()
        self.assertEqual(res["data"], [{"id": 1}])
        self.assertEqual(m.seen[0]["headers"]["Authorization"], "Bearer nxk_t")
        self.assertEqual(m.seen[0]["path"], "/data/v1/db/query")
        self.assertEqual(m.seen[0]["json"], {"target": "users", "operation": "SELECT", "filter": {"a": 1}, "limit": 5})

    def test_cache_get_none_on_404_and_encodes_keys(self):
        m = Mock(lambda r, n: (404, {"code": "NOT_FOUND", "detail": "Key not found"}, {}) if r["path"].endswith("missing") else (200, {"key": "a b", "value": "v"}, {}))
        n = Infralio("k", m.url)
        self.assertIsNone(n.cache.get("missing"))
        self.assertEqual(n.cache.get("a b"), "v")
        m.close()
        self.assertEqual(m.seen[1]["path"], "/data/v1/cache/a%20b")

    def test_errors_expose_status_and_code(self):
        m = Mock(lambda r, n: (403, {"code": "INSUFFICIENT_SCOPE", "detail": "API key lacks required scope: cache:write"}, {}))
        n = Infralio("k", m.url, retries=0)
        with self.assertRaises(InfralioError) as ctx:
            n.cache.set("k", "v")
        m.close()
        self.assertEqual((ctx.exception.status, ctx.exception.code), (403, "INSUFFICIENT_SCOPE"))
        self.assertIn("cache:write", str(ctx.exception))

    def test_retries_get_on_503_but_not_post(self):
        m = Mock(lambda r, n: (503, {"code": "X", "detail": "busy"}, {}) if n < 3 else (200, {"key": "k", "value": "ok"}, {}))
        n = Infralio("k", m.url, retries=3)
        self.assertEqual(n.cache.get("k"), "ok")
        self.assertEqual(len(m.seen), 3)
        m.close()
        m2 = Mock(lambda r, n: (503, {"code": "X", "detail": "busy"}, {}))
        n2 = Infralio("k", m2.url, retries=3)
        with self.assertRaises(InfralioError):
            n2.db.insert("t", {"a": 1})
        m2.close()
        self.assertEqual(len(m2.seen), 1)

    def test_storage_upload_multipart_and_download_bytes(self):
        m = Mock(lambda r, n: (201, {"key": "docs/a.txt"}, {}) if r["method"] == "POST" else (200, bytes([1, 2, 3, 255]), {}))
        n = Infralio("k", m.url)
        n.storage.upload("docs/a.txt", b"hello", content_type="text/plain")
        data = n.storage.download("docs/a.txt")
        m.close()
        self.assertEqual(m.seen[0]["path"], "/data/v1/storage/objects?key=docs%2Fa.txt")
        self.assertTrue(m.seen[0]["headers"]["Content-Type"].startswith("multipart/form-data; boundary="))
        self.assertIn(b'filename="a.txt"', m.seen[0]["raw"])
        self.assertIn(b"hello", m.seen[0]["raw"])
        self.assertEqual(data, bytes([1, 2, 3, 255]))

    def test_documented_routes(self):
        m = Mock(lambda r, n: (200, {"value": "x"}, {}))
        n = Infralio("k", m.url)
        n.auth.sign_in("a@b.co", "pw")
        n.events.publish("order.created", {"id": 1})
        n.workflows.run("wf-1", {"x": 1})
        n.secrets.get("STRIPE_KEY")
        n.ai.search("hello", top_k=3, answer=True)
        n.errors.report(ValueError("boom"), {"u": 1})
        m.close()
        self.assertEqual([f"{r['method']} {r['path']}" for r in m.seen], [
            "POST /data/v1/auth/signin", "POST /data/v1/events", "POST /data/v1/workflows/wf-1/run",
            "GET /data/v1/secrets/STRIPE_KEY", "POST /data/v1/ai/documents/query", "POST /data/v1/errors"])
        self.assertEqual(m.seen[5]["json"]["message"], "boom")
        self.assertIn("ValueError", m.seen[5]["json"]["stack"])

    def test_network_error(self):
        n = Infralio("k", "http://127.0.0.1:1", retries=0)
        with self.assertRaises(InfralioError) as ctx:
            n.cache.get("x")
        self.assertEqual((ctx.exception.status, ctx.exception.code), (0, "NETWORK_ERROR"))

    def test_realtime_url(self):
        self.assertEqual(Infralio("nxk_x", "https://api.example.com/").realtime.url(), "wss://api.example.com/ws?apiKey=nxk_x")


if __name__ == "__main__":
    unittest.main()
