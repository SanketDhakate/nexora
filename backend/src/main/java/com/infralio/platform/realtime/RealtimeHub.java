package com.infralio.platform.realtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

/** In-process pub/sub with presence. Channels are namespaced per project; a client can never address another project's channel. Single-node (Redis fan-out is the scale-out path). */
@Component
public class RealtimeHub {
    private static final Logger log = LoggerFactory.getLogger(RealtimeHub.class);
    public static final int MAX_CHANNELS_PER_SESSION = 50;

    public record Client(String clientId, WebSocketSession session, UUID projectId, String label, Set<String> channels) {}

    private final ObjectMapper mapper;
    private final ConcurrentHashMap<String, Set<Client>> channels = new ConcurrentHashMap<>();   // "project|channel" -> clients

    public RealtimeHub(ObjectMapper mapper) { this.mapper = mapper; }

    private static String ck(UUID project, String channel) { return project + "|" + channel; }

    public boolean subscribe(Client c, String channel) {
        if (c.channels().size() >= MAX_CHANNELS_PER_SESSION && !c.channels().contains(channel)) return false;
        channels.computeIfAbsent(ck(c.projectId(), channel), k -> ConcurrentHashMap.newKeySet()).add(c);
        c.channels().add(channel);
        broadcastPresence(c.projectId(), channel, "join", c);
        return true;
    }

    public void unsubscribe(Client c, String channel) {
        Set<Client> set = channels.get(ck(c.projectId(), channel));
        if (set != null && set.remove(c)) {
            if (set.isEmpty()) channels.remove(ck(c.projectId(), channel), set);
            broadcastPresence(c.projectId(), channel, "leave", c);
        }
        c.channels().remove(channel);
    }

    public void disconnect(Client c) { new ArrayList<>(c.channels()).forEach(ch -> unsubscribe(c, ch)); }

    public List<Map<String, String>> members(UUID project, String channel) {
        Set<Client> set = channels.get(ck(project, channel));
        if (set == null) return List.of();
        List<Map<String, String>> out = new ArrayList<>();
        for (Client c : set) out.add(Map.of("clientId", c.clientId(), "label", c.label() == null ? "" : c.label()));
        return out;
    }

    public int publish(UUID project, String channel, JsonNode data, String fromClientId) {
        ObjectNode msg = mapper.createObjectNode();
        msg.put("type", "message");
        msg.put("channel", channel);
        msg.set("data", data);
        if (fromClientId != null) msg.put("from", fromClientId);
        return fanOut(channels.get(ck(project, channel)), msg);
    }

    private void broadcastPresence(UUID project, String channel, String event, Client who) {
        ObjectNode msg = mapper.createObjectNode();
        msg.put("type", "presence");
        msg.put("channel", channel);
        msg.put("event", event);
        msg.put("clientId", who.clientId());
        msg.put("label", who.label() == null ? "" : who.label());
        msg.set("members", mapper.valueToTree(members(project, channel)));
        fanOut(channels.get(ck(project, channel)), msg);
        if (event.equals("leave")) send(who, msg);
    }

    private int fanOut(Set<Client> set, ObjectNode msg) {
        if (set == null) return 0;
        int n = 0;
        for (Client c : set) if (send(c, msg)) n++;
        return n;
    }

    public boolean send(Client c, JsonNode msg) {
        try {
            if (!c.session().isOpen()) return false;
            c.session().sendMessage(new TextMessage(mapper.writeValueAsString(msg)));
            return true;
        } catch (IOException | RuntimeException e) {
            log.debug("realtime send failed for {}: {}", c.clientId(), e.getMessage());
            return false;
        }
    }

    public int connectionCount() { return channels.values().stream().mapToInt(Set::size).sum(); }
}
