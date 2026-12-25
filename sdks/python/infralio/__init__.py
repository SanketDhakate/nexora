"""Infralio Python SDK. Standard library only (urllib); synchronous.

    from infralio import Infralio
    n = Infralio(api_key="nxk_...", base_url="https://api.example.com")
    n.cache.set("greeting", "hello", ttl_seconds=60)
"""
from __future__ import annotations

import json
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from typing import Any, Dict, List, Optional

__all__ = ["Infralio", "InfralioError"]
__version__ = "0.1.0"


class InfralioError(Exception):
    """Raised for every non-2xx response and for network failures (status == 0)."""

    def __init__(self, status: int, code: str, message: str, field_errors: Optional[Dict[str, str]] = None):
        super().__init__(message)
        self.status = status
        self.code = code
        self.field_errors = field_errors


def _q(value: str) -> str:
    return urllib.parse.quote(value, safe="")


class Infralio:
    def __init__(self, api_key: str, base_url: str = "http://localhost:8080", timeout: float = 30.0, retries: int = 2):
        if not api_key:
            raise ValueError("api_key is required")
        self.api_key = api_key
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self.retries = retries
        self.db = _Db(self)
        self.cache = _Cache(self)
        self.storage = _Storage(self)
        self.realtime = _Realtime(self)
        self.notifications = _Notifications(self)
        self.workflows = _Workflows(self)
        self.events = _Events(self)
        self.errors = _Errors(self)
        self.secrets = _Secrets(self)
        self.auth = _Auth(self)
        self.ai = _Ai(self)

    def _request(self, method: str, path: str, *, body: Any = None, query: Optional[Dict[str, Any]] = None,
                 raw_body: Optional[bytes] = None, content_type: Optional[str] = None, want_bytes: bool = False) -> Any:
        url = self.base_url + path
        if query:
            pairs = {k: v for k, v in query.items() if v is not None}
            if pairs:
                url += "?" + urllib.parse.urlencode(pairs)
        data = raw_body if raw_body is not None else (json.dumps(body).encode() if body is not None else None)
        headers = {"Authorization": "Bearer " + self.api_key, "User-Agent": "infralio-python/" + __version__}
        if data is not None:
            headers["Content-Type"] = content_type or "application/json"
        idempotent = method in ("GET", "PUT", "DELETE")
        attempt = 0
        while True:
            req = urllib.request.Request(url, data=data, method=method, headers=headers)
            try:
                with urllib.request.urlopen(req, timeout=self.timeout) as res:
                    payload = res.read()
                    if want_bytes:
                        return payload
                    return json.loads(payload) if payload else None
            except urllib.error.HTTPError as e:
                status = e.code
                text = e.read()
                retryable = idempotent if status in (502, 503) else status == 429
                if retryable and attempt < self.retries:
                    retry_after = e.headers.get("Retry-After")
                    delay = min(float(retry_after), 10.0) if retry_after and retry_after.replace(".", "", 1).isdigit() else min(0.2 * 2 ** attempt, 2.0)
                    attempt += 1
                    time.sleep(delay)
                    continue
                try:
                    err = json.loads(text)
                except ValueError:
                    err = {}
                raise InfralioError(status, err.get("code", "HTTP_%d" % status), err.get("detail", e.reason), err.get("errors")) from None
            except (urllib.error.URLError, TimeoutError, OSError) as e:
                if idempotent and attempt < self.retries:
                    attempt += 1
                    time.sleep(min(0.2 * 2 ** (attempt - 1), 2.0))
                    continue
                reason = getattr(e, "reason", e)
                raise InfralioError(0, "NETWORK_ERROR", "timed out" if "timed out" in str(reason) else str(reason)) from None


class _Group:
    def __init__(self, client: Infralio):
        self.c = client


class _Db(_Group):
    def query(self, request: Dict[str, Any]) -> Dict[str, Any]:
        """Raw router request: target, operation (SELECT/INSERT/UPDATE/DELETE/RAW_READ/RAW_WRITE/COMMAND), filter, values, limit, statement, params, command."""
        return self.c._request("POST", "/data/v1/db/query", body=request)

    def select(self, target: str, filter: Optional[dict] = None, limit: Optional[int] = None):
        return self.query({"target": target, "operation": "SELECT", "filter": filter, "limit": limit})

    def insert(self, target: str, values: dict):
        return self.query({"target": target, "operation": "INSERT", "values": values})

    def update(self, target: str, filter: dict, values: dict):
        return self.query({"target": target, "operation": "UPDATE", "filter": filter, "values": values})

    def delete(self, target: str, filter: dict):
        return self.query({"target": target, "operation": "DELETE", "filter": filter})

    def sql(self, statement: str, params: Optional[list] = None):
        return self.query({"operation": "RAW_READ", "statement": statement, "params": params or []})

    def exec(self, statement: str, params: Optional[list] = None):
        return self.query({"operation": "RAW_WRITE", "statement": statement, "params": params or []})


class _Cache(_Group):
    def get(self, key: str) -> Optional[str]:
        try:
            return self.c._request("GET", "/data/v1/cache/" + _q(key))["value"]
        except InfralioError as e:
            if e.status == 404:
                return None
            raise

    def set(self, key: str, value: str, ttl_seconds: Optional[int] = None) -> None:
        self.c._request("PUT", "/data/v1/cache/" + _q(key), body={"value": value, "ttlSeconds": ttl_seconds})

    def delete(self, key: str) -> None:
        self.c._request("DELETE", "/data/v1/cache/" + _q(key))


class _Storage(_Group):
    def upload(self, key: str, data: bytes, content_type: str = "application/octet-stream") -> Dict[str, Any]:
        boundary = "infralio" + uuid.uuid4().hex
        filename = key.rsplit("/", 1)[-1] or "file"
        head = ('--%s\r\nContent-Disposition: form-data; name="file"; filename="%s"\r\nContent-Type: %s\r\n\r\n' % (boundary, filename.replace('"', ""), content_type)).encode()
        payload = head + (data if isinstance(data, bytes) else data.encode()) + ("\r\n--%s--\r\n" % boundary).encode()
        return self.c._request("POST", "/data/v1/storage/objects", query={"key": key}, raw_body=payload, content_type="multipart/form-data; boundary=" + boundary)

    def list(self, prefix: Optional[str] = None) -> List[Dict[str, Any]]:
        return self.c._request("GET", "/data/v1/storage/objects", query={"prefix": prefix})

    def download(self, key: str) -> bytes:
        return self.c._request("GET", "/data/v1/storage/object", query={"key": key}, want_bytes=True)

    def delete(self, key: str) -> None:
        self.c._request("DELETE", "/data/v1/storage/object", query={"key": key})

    def signed_url(self, key: str, expires_in_seconds: int = 3600) -> Dict[str, Any]:
        return self.c._request("POST", "/data/v1/storage/signed-url", body={"key": key, "expiresInSeconds": expires_in_seconds})


class _Realtime(_Group):
    def publish(self, channel: str, data: Any) -> Dict[str, Any]:
        return self.c._request("POST", "/data/v1/realtime/publish", body={"channel": channel, "data": data})

    def url(self) -> str:
        return self.c.base_url.replace("http", "ws", 1) + "/ws?apiKey=" + _q(self.c.api_key)


class _Notifications(_Group):
    def send(self, channel: str, to: str, *, template: Optional[str] = None, subject: Optional[str] = None,
             body: Optional[str] = None, vars: Optional[Dict[str, str]] = None) -> Dict[str, Any]:
        return self.c._request("POST", "/data/v1/notifications/send", body={"channel": channel, "to": to, "template": template, "subject": subject, "body": body, "vars": vars or {}})


class _Workflows(_Group):
    def run(self, workflow_id: str, payload: Optional[dict] = None) -> Dict[str, Any]:
        return self.c._request("POST", "/data/v1/workflows/%s/run" % _q(workflow_id), body=payload or {})


class _Events(_Group):
    def publish(self, name: str, payload: Optional[dict] = None) -> Dict[str, Any]:
        return self.c._request("POST", "/data/v1/events", body={"name": name, "payload": payload or {}})


class _Errors(_Group):
    def report(self, error: BaseException, context: Optional[dict] = None) -> Dict[str, Any]:
        import traceback
        stack = "".join(traceback.format_exception(type(error), error, error.__traceback__))
        return self.c._request("POST", "/data/v1/errors", body={"message": str(error) or type(error).__name__, "stack": stack, "level": "ERROR", "context": context})


class _Secrets(_Group):
    def get(self, name: str) -> str:
        return self.c._request("GET", "/data/v1/secrets/" + _q(name))["value"]


class _Auth(_Group):
    def sign_up(self, email: str, password: str, display_name: Optional[str] = None) -> Dict[str, Any]:
        return self.c._request("POST", "/data/v1/auth/signup", body={"email": email, "password": password, "displayName": display_name})

    def sign_in(self, email: str, password: str) -> Dict[str, Any]:
        return self.c._request("POST", "/data/v1/auth/signin", body={"email": email, "password": password})

    def verify(self, token: str) -> Dict[str, Any]:
        return self.c._request("POST", "/data/v1/auth/verify", body={"token": token})


class _Ai(_Group):
    def chat(self, messages: List[Dict[str, str]], *, provider: Optional[str] = None, model: Optional[str] = None,
             max_tokens: Optional[int] = None, temperature: Optional[float] = None) -> Dict[str, Any]:
        return self.c._request("POST", "/data/v1/ai/chat", body={"messages": messages, "provider": provider, "model": model, "maxTokens": max_tokens, "temperature": temperature})

    def embed(self, inputs: Any, provider: Optional[str] = None) -> Dict[str, Any]:
        return self.c._request("POST", "/data/v1/ai/embeddings", body={"input": inputs if isinstance(inputs, list) else [inputs], "provider": provider})

    def ingest(self, text: str, collection: Optional[str] = None, metadata: Optional[dict] = None, provider: Optional[str] = None) -> Dict[str, Any]:
        return self.c._request("POST", "/data/v1/ai/documents", body={"text": text, "collection": collection, "metadata": metadata, "provider": provider})

    def search(self, query: str, collection: Optional[str] = None, top_k: Optional[int] = None, answer: bool = False, provider: Optional[str] = None) -> Dict[str, Any]:
        return self.c._request("POST", "/data/v1/ai/documents/query", body={"query": query, "collection": collection, "topK": top_k, "answer": answer, "provider": provider})
