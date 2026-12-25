package com.infralio.platform.workflows;

import com.fasterxml.jackson.databind.JsonNode;
import com.infralio.platform.common.*;
import com.infralio.platform.gateway.*;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** Application-defined events: trigger EVENT workflows and fan out to outbound webhooks. Platform-reserved prefixes are rejected. */
@RestController
public class EventsController {
    public record PublishRequest(String name, JsonNode payload) {}
    private static final Pattern NAME = Pattern.compile("^[a-z0-9_.\\-]{1,80}$");
    private static final List<String> RESERVED = List.of("api_key.", "deployment.", "workflow.", "alert.", "error.", "billing.");
    private final ApplicationEventPublisher events;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;

    public EventsController(ApplicationEventPublisher events, com.fasterxml.jackson.databind.ObjectMapper mapper) { this.events = events; this.mapper = mapper; }

    @PostMapping("/data/v1/events")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> publish(@RequestBody PublishRequest r, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) {
        p.require("events:publish");
        if (r.name() == null || !NAME.matcher(r.name()).matches()) throw ApiException.badRequest("INVALID_EVENT", "Event name must match [a-z0-9_.-]{1,80}");
        if (RESERVED.stream().anyMatch(r.name()::startsWith)) throw ApiException.badRequest("RESERVED_EVENT", "That event name prefix is reserved for the platform");
        Map<String, Object> payload = r.payload() == null || !r.payload().isObject() ? new HashMap<>() : mapper.convertValue(r.payload(), new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
        events.publishEvent(new PlatformEvent(p.orgId(), p.projectId(), r.name(), payload));
        return Map.of("accepted", true);
    }
}
