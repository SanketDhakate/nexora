package com.infralio.platform.realtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.infralio.platform.common.*;
import com.infralio.platform.gateway.ApiKeyAuthFilter;
import com.infralio.platform.gateway.ApiPrincipal;
import com.infralio.platform.org.Role;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.context.event.EventListener;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
public class RealtimeController {
    public record PublishRequest(String channel, JsonNode data) {}
    private static final Pattern CHANNEL = Pattern.compile("^[A-Za-z0-9:_.\\-]{1,100}$");
    private final RealtimeHub hub;
    private final ProjectAccess access;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;

    public RealtimeController(RealtimeHub hub, ProjectAccess access, com.fasterxml.jackson.databind.ObjectMapper mapper) {
        this.hub = hub;
        this.access = access;
        this.mapper = mapper;
    }

    @PostMapping("/data/v1/realtime/publish")
    public Map<String, Object> publish(@RequestBody PublishRequest req, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) {
        p.require("realtime:publish");
        if (req.channel() == null || !CHANNEL.matcher(req.channel()).matches()) throw ApiException.badRequest("INVALID_CHANNEL", "Invalid channel name");
        return Map.of("delivered", hub.publish(p.projectId(), req.channel(), req.data() == null ? mapper.nullNode() : req.data(), null));
    }

    @GetMapping("/api/v1/orgs/{orgId}/projects/{projectId}/realtime/presence")
    public List<Map<String, String>> presence(@PathVariable UUID orgId, @PathVariable UUID projectId, @RequestParam String channel, Authentication a) {
        access.require(orgId, projectId, CurrentUser.id(a), Role.VIEWER);
        return hub.members(projectId, channel);
    }

    /** Every platform event is also pushed to the project's "events" channel (live notifications in the console). */
    @EventListener
    public void onEvent(PlatformEvent e) {
        if (e.projectId() == null) return;
        hub.publish(e.projectId(), "events", mapper.valueToTree(Map.of("event", e.name(), "payload", e.payload())), null);
    }
}
