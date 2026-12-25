package com.infralio.platform.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.*;
import com.infralio.platform.databases.DbRequest;
import com.infralio.platform.gateway.*;
import com.infralio.platform.notifications.NotificationService;
import com.infralio.platform.router.RouterService;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * Model Context Protocol server (JSON-RPC 2.0 over HTTP POST, stateless). Lets MCP-capable AI clients use a project's
 * data through its API key; each tool is gated by the same scopes as the REST data plane.
 */
@RestController
public class McpController {
    private final ObjectMapper mapper;
    private final RouterService router;
    private final AiService ai;
    private final NotificationService notifications;

    public McpController(ObjectMapper mapper, RouterService router, AiService ai, NotificationService notifications) { this.mapper = mapper; this.router = router; this.ai = ai; this.notifications = notifications; }

    private ObjectNode tool(String name, String desc, String scope, ObjectNode props, String... required) {
        ObjectNode schema = mapper.createObjectNode().put("type", "object");
        schema.set("properties", props);
        ArrayNode req = schema.putArray("required");
        for (String r : required) req.add(r);
        ObjectNode t = mapper.createObjectNode().put("name", name).put("description", desc + " (requires API key scope " + scope + ")");
        t.set("inputSchema", schema);
        return t;
    }

    private ObjectNode prop(String type, String desc) { return mapper.createObjectNode().put("type", type).put("description", desc); }

    ArrayNode tools() {
        ArrayNode a = mapper.createArrayNode();
        ObjectNode q = mapper.createObjectNode();
        q.set("target", prop("string", "Table, collection or index name"));
        q.set("filter", prop("object", "Equality filter, e.g. {\"status\":\"open\"}"));
        q.set("limit", prop("integer", "Max rows (default 50, max 500)"));
        a.add(tool("query_database", "Read rows through the Smart Data Router", "database:read", q, "target"));
        ObjectNode s = mapper.createObjectNode();
        s.set("query", prop("string", "Natural-language search query"));
        s.set("collection", prop("string", "Document collection (default 'default')"));
        s.set("topK", prop("integer", "Number of matches (default 5)"));
        a.add(tool("search_documents", "Semantic search over ingested documents", "ai:invoke", s, "query"));
        ObjectNode n = mapper.createObjectNode();
        n.set("channel", prop("string", "EMAIL, SMS or PUSH"));
        n.set("to", prop("string", "Recipient address / number / device target"));
        n.set("subject", prop("string", "Subject (email)"));
        n.set("body", prop("string", "Message body"));
        a.add(tool("send_notification", "Queue a notification", "notifications:send", n, "channel", "to", "body"));
        return a;
    }

    @PostMapping("/mcp")
    public ResponseEntity<JsonNode> rpc(@RequestBody JsonNode req, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) {
        JsonNode id = req.get("id");
        String method = req.path("method").asText("");
        if (id == null || id.isNull()) return ResponseEntity.accepted().build();   // notification
        ObjectNode res = mapper.createObjectNode().put("jsonrpc", "2.0");
        res.set("id", id);
        try {
            switch (method) {
                case "initialize" -> {
                    ObjectNode r = res.putObject("result");
                    r.put("protocolVersion", "2025-03-26");
                    r.putObject("capabilities").putObject("tools");
                    r.putObject("serverInfo").put("name", "infralio").put("version", "0.1.0");
                }
                case "ping" -> res.putObject("result");
                case "tools/list" -> res.putObject("result").set("tools", tools());
                case "tools/call" -> res.set("result", call(req.path("params"), p));
                default -> res.set("error", mapper.createObjectNode().put("code", -32601).put("message", "Method not found"));
            }
        } catch (Exception e) {
            res.remove("result");
            res.set("error", mapper.createObjectNode().put("code", -32603).put("message", "Internal error"));
        }
        return ResponseEntity.ok(res);
    }

    private JsonNode call(JsonNode params, ApiPrincipal p) {
        String name = params.path("name").asText("");
        JsonNode args = params.path("arguments");
        try {
            Object out;
            switch (name) {
                case "query_database" -> {
                    p.require("database:read");
                    Map<String, Object> filter = args.has("filter") ? mapper.convertValue(args.get("filter"), Map.class) : null;
                    int limit = Math.max(1, Math.min(500, args.path("limit").asInt(50)));
                    out = router.execute(p.orgId(), p.projectId(), new DbRequest(args.path("target").asText(), "SELECT", filter, null, limit, null, null, null)).data();
                }
                case "search_documents" -> {
                    p.require("ai:invoke");
                    out = ai.query(p.orgId(), p.projectId(), new AiService.QueryRequest(args.path("collection").asText(null), args.path("query").asText(""), args.path("topK").asInt(5), false, null));
                }
                case "send_notification" -> {
                    p.require("notifications:send");
                    out = Map.of("deliveryId", notifications.enqueue(p.orgId(), p.projectId(), new NotificationService.SendRequest(args.path("channel").asText("").toUpperCase(Locale.ROOT), args.path("to").asText(""), null, args.path("subject").asText(null), args.path("body").asText(""), Map.of())).toString());
                }
                default -> { return toolResult("Unknown tool: " + name, true); }
            }
            return toolResult(mapper.writeValueAsString(out), false);
        } catch (com.infralio.platform.common.ApiException e) {
            return toolResult(e.getMessage(), true);
        } catch (Exception e) {
            return toolResult("Tool failed", true);
        }
    }

    private JsonNode toolResult(String text, boolean error) {
        ObjectNode r = mapper.createObjectNode();
        r.putArray("content").add(mapper.createObjectNode().put("type", "text").put("text", text));
        r.put("isError", error);
        return r;
    }
}
