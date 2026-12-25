package com.infralio.platform.notifications;

import com.infralio.platform.common.CurrentUser;
import com.infralio.platform.gateway.ApiKeyAuthFilter;
import com.infralio.platform.gateway.ApiPrincipal;
import com.infralio.platform.notifications.NotificationService.*;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
public class NotificationController {
    private final NotificationService svc;

    public NotificationController(NotificationService svc) { this.svc = svc; }

    @GetMapping("/api/v1/orgs/{orgId}/notifications/templates")
    public List<Map<String, Object>> templates(@PathVariable UUID orgId, Authentication a) { return svc.templates(orgId, CurrentUser.id(a)); }

    @PostMapping("/api/v1/orgs/{orgId}/notifications/templates")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@PathVariable UUID orgId, @Valid @RequestBody TemplateRequest r, Authentication a) { return svc.createTemplate(orgId, CurrentUser.id(a), r); }

    @DeleteMapping("/api/v1/orgs/{orgId}/notifications/templates/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID id, Authentication a) { svc.deleteTemplate(orgId, CurrentUser.id(a), id); }

    @GetMapping("/api/v1/orgs/{orgId}/notifications/deliveries")
    public List<Map<String, Object>> deliveries(@PathVariable UUID orgId, Authentication a) { return svc.deliveries(orgId, CurrentUser.id(a)); }

    @PostMapping("/api/v1/orgs/{orgId}/projects/{projectId}/notifications/send")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> send(@PathVariable UUID orgId, @PathVariable UUID projectId, @Valid @RequestBody SendRequest r, Authentication a) {
        return svc.sendFromConsole(orgId, projectId, CurrentUser.id(a), r);
    }

    @PostMapping("/data/v1/notifications/send")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> dataSend(@Valid @RequestBody SendRequest r, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) {
        p.require("notifications:send");
        return Map.of("id", svc.enqueue(p.orgId(), p.projectId(), r), "status", "QUEUED");
    }
}
