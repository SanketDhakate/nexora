package com.infralio.sdk;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Dependency-free test runner: `javac` then `java com.infralio.sdk.SdkTest`. Exits non-zero on any failure. */
public final class SdkTest {
    record Seen(String method, String uri, Map<String, List<String>> headers, byte[] body) {
        String text() { return new String(body, StandardCharsets.UTF_8); }
        String header(String n) { return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(n)).map(e -> e.getValue().get(0)).findFirst().orElse(null); }
    }

    interface Handler { Object[] handle(Seen s, int n); } // {status, payload(String|byte[]), Map headers?}

    static final class Mock {
        final List<Seen> seen = new ArrayList<>();
        final HttpServer srv;
        Mock(Handler h) throws Exception {
            srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            srv.createContext("/", ex -> {
                byte[] body = ex.getRequestBody().readAllBytes();
                Seen s = new Seen(ex.getRequestMethod(), ex.getRequestURI().toString(), Map.copyOf(ex.getRequestHeaders()), body);
                int n;
                synchronized (seen) { seen.add(s); n = seen.size(); }
                Object[] r = h.handle(s, n);
                byte[] out = r[1] instanceof byte[] b ? b : ((String) r[1]).getBytes(StandardCharsets.UTF_8);
                if (r.length > 2) ((Map<?, ?>) r[2]).forEach((k, v) -> ex.getResponseHeaders().add((String) k, (String) v));
                ex.sendResponseHeaders((Integer) r[0], out.length == 0 ? -1 : out.length);
                if (out.length > 0) ex.getResponseBody().write(out);
                ex.close();
            });
            srv.start();
        }
        String url() { return "http://127.0.0.1:" + srv.getAddress().getPort(); }
        void close() { srv.stop(0); }
    }

    static int failures = 0, run = 0;

    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
    static void eq(Object a, Object b, String msg) { check(java.util.Objects.equals(a, b), msg + " expected=" + b + " actual=" + a); }

    interface T { void run() throws Exception; }

    static void test(String name, T t) {
        run++;
        try { t.run(); System.out.println("ok   " + name); }
        catch (Throwable e) { failures++; System.out.println("FAIL " + name + ": " + e); e.printStackTrace(System.out); }
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) {
        test("json round trip incl. escapes, unicode, numbers", () -> {
            Object o = Json.parse("{\"a\":[1,2.5,-3,true,false,null],\"s\":\"q\\\"\\n\\u00e9\",\"n\":{}}");
            Map<String, Object> m = (Map<String, Object>) o;
            eq(((List<Object>) m.get("a")).get(0), 1L, "long");
            eq(((List<Object>) m.get("a")).get(1), 2.5, "double");
            eq(m.get("s"), "q\"\né", "string");
            eq(Json.parse(Json.write(m)), m, "round trip");
            eq(Json.write(Map.of("k", "a\u0001b")), "{\"k\":\"a\\u0001b\"}", "control char");
        });
        test("json rejects malformed input", () -> {
            for (String bad : new String[] {"{", "[1,]", "{\"a\" 1}", "\"abc", "tru", "1 2", "", "-", "[".repeat(300)}) {
                try { Json.parse(bad); throw new AssertionError("accepted: " + bad.substring(0, Math.min(10, bad.length()))); }
                catch (IllegalArgumentException expected) { /* ok */ }
            }
        });
        test("db.select sends bearer auth and body", () -> {
            Mock m = new Mock((s, n) -> new Object[] {200, "{\"data\":[{\"id\":1}]}"});
            try {
                Infralio c = new Infralio("nxk_t", m.url());
                Map<String, Object> r = c.db.select("users", Map.of("a", 1), 5);
                eq(((List<Object>) r.get("data")).size(), 1, "rows");
                eq(m.seen.get(0).header("Authorization"), "Bearer nxk_t", "auth");
                eq(m.seen.get(0).uri(), "/data/v1/db/query", "path");
                Map<String, Object> body = (Map<String, Object>) Json.parse(m.seen.get(0).text());
                eq(body.get("operation"), "SELECT", "op");
                eq(body.get("limit"), 5L, "limit");
            } finally { m.close(); }
        });
        test("cache.get returns null on 404 and encodes keys", () -> {
            Mock m = new Mock((s, n) -> s.uri().endsWith("missing") ? new Object[] {404, "{\"code\":\"NOT_FOUND\",\"detail\":\"no\"}"} : new Object[] {200, "{\"key\":\"a b\",\"value\":\"v\"}"});
            try {
                Infralio c = new Infralio("k", m.url());
                check(c.cache.get("missing") == null, "null on 404");
                eq(c.cache.get("a b"), "v", "value");
                eq(m.seen.get(1).uri(), "/data/v1/cache/a%20b", "encoded");
            } finally { m.close(); }
        });
        test("errors expose status/code/message", () -> {
            Mock m = new Mock((s, n) -> new Object[] {403, "{\"code\":\"INSUFFICIENT_SCOPE\",\"detail\":\"lacks cache:write\"}"});
            try {
                Infralio c = new Infralio("k", m.url(), Duration.ofSeconds(5), 0);
                try { c.cache.set("k", "v", null); throw new AssertionError("no exception"); }
                catch (InfralioException e) { eq(e.status(), 403, "status"); eq(e.code(), "INSUFFICIENT_SCOPE", "code"); check(e.getMessage().contains("cache:write"), "msg"); }
            } finally { m.close(); }
        });
        test("retries GET on 503 but not POST", () -> {
            AtomicInteger posts = new AtomicInteger();
            Mock m = new Mock((s, n) -> s.method().equals("POST") ? new Object[] {503, "{}"} : n < 3 ? new Object[] {503, "{}"} : new Object[] {200, "{\"value\":\"ok\"}"});
            try {
                Infralio c = new Infralio("k", m.url(), Duration.ofSeconds(5), 3);
                eq(c.cache.get("k"), "ok", "eventually ok");
                eq(m.seen.size(), 3, "3 attempts");
                try { c.db.insert("t", Map.of("a", 1)); throw new AssertionError("no exception"); } catch (InfralioException e) { eq(e.status(), 503, "status"); }
                eq(m.seen.size(), 4, "POST attempted once");
            } finally { m.close(); }
        });
        test("storage upload is multipart; download returns raw bytes", () -> {
            Mock m = new Mock((s, n) -> s.method().equals("POST") ? new Object[] {201, "{\"key\":\"docs/a.txt\"}"} : new Object[] {200, new byte[] {1, 2, 3, (byte) 255}});
            try {
                Infralio c = new Infralio("k", m.url());
                c.storage.upload("docs/a.txt", "hello".getBytes(StandardCharsets.UTF_8), "text/plain");
                byte[] d = c.storage.download("docs/a.txt");
                eq(m.seen.get(0).uri(), "/data/v1/storage/objects?key=docs%2Fa.txt", "upload uri");
                check(m.seen.get(0).header("Content-Type").startsWith("multipart/form-data; boundary="), "multipart");
                check(m.seen.get(0).text().contains("filename=\"a.txt\"") && m.seen.get(0).text().contains("hello"), "body");
                check(java.util.Arrays.equals(d, new byte[] {1, 2, 3, (byte) 255}), "bytes");
            } finally { m.close(); }
        });
        test("documented routes", () -> {
            Mock m = new Mock((s, n) -> new Object[] {200, "{\"value\":\"x\"}"});
            try {
                Infralio c = new Infralio("k", m.url());
                c.auth.signIn("a@b.co", "pw");
                c.events.publish("order.created", Map.of("id", 1));
                c.workflows.run("wf-1", Map.of());
                c.secrets.get("STRIPE_KEY");
                c.ai.search("hello", null, 3, true);
                List<String> got = m.seen.stream().map(s -> s.method() + " " + s.uri()).toList();
                eq(got, List.of("POST /data/v1/auth/signin", "POST /data/v1/events", "POST /data/v1/workflows/wf-1/run", "GET /data/v1/secrets/STRIPE_KEY", "POST /data/v1/ai/documents/query"), "routes");
            } finally { m.close(); }
        });
        test("network failure surfaces as InfralioException status 0", () -> {
            Infralio c = new Infralio("k", "http://127.0.0.1:1", Duration.ofSeconds(2), 0);
            try { c.cache.get("x"); throw new AssertionError("no exception"); }
            catch (InfralioException e) { eq(e.status(), 0, "status"); eq(e.code(), "NETWORK_ERROR", "code"); }
        });
        test("blank api key rejected", () -> {
            try { new Infralio(" "); throw new AssertionError("accepted"); } catch (IllegalArgumentException expected) { /* ok */ }
        });

        System.out.println(run - failures + "/" + run + " passed");
        if (failures > 0) System.exit(1);
    }
}
