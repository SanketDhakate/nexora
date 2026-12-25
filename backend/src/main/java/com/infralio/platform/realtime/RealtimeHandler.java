package com.infralio.platform.realtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/** Protocol: {"type":"subscribe|unsubscribe|publish|ping","channel":"name","data":{...}} -> {"type":"ack|error|message|presence|pong"} */
@Component
public class RealtimeHandler extends TextWebSocketHandler {
    private static final Pattern CHANNEL = Pattern.compile("^[A-Za-z0-9:_.\\-]{1,100}$");
    private static final int MAX_MSG_PER_SECOND = 30;
    private final RealtimeHub hub;
    private final ObjectMapper mapper;
    private final ConcurrentHashMap<String, RealtimeHub.Client> clients = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, long[]> windows = new ConcurrentHashMap<>();   // sessionId -> {windowStartMs, count}

    public RealtimeHandler(RealtimeHub hub, ObjectMapper mapper) { this.hub = hub; this.mapper = mapper; }

    @Override
    public void afterConnectionEstablished(WebSocketSession raw) {
        RealtimeConfig.Principal p = (RealtimeConfig.Principal) raw.getAttributes().get("principal");
        WebSocketSession s = new ConcurrentWebSocketSessionDecorator(raw, 5000, 256 * 1024);
        s.setTextMessageSizeLimit(64 * 1024);
        RealtimeHub.Client c = new RealtimeHub.Client((String) raw.getAttributes().get("clientId"), s, p.projectId(), p.label(), ConcurrentHashMap.newKeySet());
        clients.put(raw.getId(), c);
        hub.send(c, mapper.createObjectNode().put("type", "ready").put("clientId", c.clientId()));
    }

    private boolean allowed(String sessionId) {
        long now = System.currentTimeMillis();
        long[] w = windows.computeIfAbsent(sessionId, k -> new long[]{now, 0});
        synchronized (w) {
            if (now - w[0] >= 1000) { w[0] = now; w[1] = 0; }
            return ++w[1] <= MAX_MSG_PER_SECOND;
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession raw, TextMessage text) {
        RealtimeHub.Client c = clients.get(raw.getId());
        RealtimeConfig.Principal p = (RealtimeConfig.Principal) raw.getAttributes().get("principal");
        if (c == null) return;
        if (!allowed(raw.getId())) { err(c, "RATE_LIMITED", "Too many messages"); return; }
        JsonNode m;
        try { m = mapper.readTree(text.getPayload()); } catch (Exception e) { err(c, "MALFORMED", "Invalid JSON"); return; }
        String type = m.path("type").asText("");
        String channel = m.path("channel").asText("");
        switch (type) {
            case "ping" -> hub.send(c, mapper.createObjectNode().put("type", "pong"));
            case "subscribe" -> {
                if (!p.canSubscribe()) { err(c, "FORBIDDEN", "Missing realtime:subscribe"); return; }
                if (!CHANNEL.matcher(channel).matches()) { err(c, "INVALID_CHANNEL", "Invalid channel name"); return; }
                if (!hub.subscribe(c, channel)) { err(c, "LIMIT", "Too many channels"); return; }
                hub.send(c, mapper.createObjectNode().put("type", "ack").put("action", "subscribe").put("channel", channel));
            }
            case "unsubscribe" -> {
                hub.unsubscribe(c, channel);
                hub.send(c, mapper.createObjectNode().put("type", "ack").put("action", "unsubscribe").put("channel", channel));
            }
            case "publish" -> {
                if (!p.canPublish()) { err(c, "FORBIDDEN", "Missing realtime:publish"); return; }
                if (!CHANNEL.matcher(channel).matches()) { err(c, "INVALID_CHANNEL", "Invalid channel name"); return; }
                int n = hub.publish(p.projectId(), channel, m.path("data"), c.clientId());
                hub.send(c, mapper.createObjectNode().put("type", "ack").put("action", "publish").put("channel", channel).put("delivered", n));
            }
            default -> err(c, "UNKNOWN_TYPE", "Unknown message type");
        }
    }

    private void err(RealtimeHub.Client c, String code, String msg) {
        hub.send(c, mapper.createObjectNode().put("type", "error").put("code", code).put("message", msg));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession raw, CloseStatus status) {
        RealtimeHub.Client c = clients.remove(raw.getId());
        windows.remove(raw.getId());
        if (c != null) hub.disconnect(c);
    }

    @Override
    public void handleTransportError(WebSocketSession raw, Throwable e) throws Exception {
        if (raw.isOpen()) raw.close(CloseStatus.SERVER_ERROR);
    }
}
