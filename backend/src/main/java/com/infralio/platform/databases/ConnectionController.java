package com.infralio.platform.databases;

import com.infralio.platform.common.CurrentUser;
import com.infralio.platform.databases.ConnectionService.*;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/orgs/{orgId}/projects/{projectId}")
public class ConnectionController {
    private final ConnectionService svc;
    private final BackupService backups;

    public ConnectionController(ConnectionService svc, BackupService backups) { this.svc = svc; this.backups = backups; }

    @PostMapping("/databases")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@PathVariable UUID orgId, @PathVariable UUID projectId, @Valid @RequestBody CreateConnectionRequest req, Authentication a) {
        return svc.create(orgId, projectId, CurrentUser.id(a), req);
    }

    @GetMapping("/databases")
    public List<Map<String, Object>> list(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) { return svc.list(orgId, projectId, CurrentUser.id(a)); }

    @DeleteMapping("/databases/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { svc.delete(orgId, projectId, CurrentUser.id(a), id); }

    @PostMapping("/databases/{id}/test")
    public Map<String, Object> test(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { return svc.test(orgId, projectId, CurrentUser.id(a), id); }

    @GetMapping("/databases/{id}/schema")
    public Map<String, Object> schema(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { return svc.schema(orgId, projectId, CurrentUser.id(a), id); }

    @GetMapping("/databases/{id}/stats")
    public Map<String, Object> stats(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { return svc.stats(orgId, projectId, CurrentUser.id(a), id); }

    @PostMapping("/databases/{id}/query")
    public Map<String, Object> query(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, @RequestBody DbRequest req, Authentication a) {
        long t0 = System.nanoTime();
        Object data = svc.explore(orgId, projectId, CurrentUser.id(a), id, req);
        return Map.of("data", data, "latencyMs", (System.nanoTime() - t0) / 1_000_000);
    }

    @GetMapping("/databases/{id}/migrations")
    public List<Map<String, Object>> migrations(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { return svc.migrations(orgId, projectId, CurrentUser.id(a), id); }

    @PostMapping("/databases/{id}/migrations")
    @ResponseStatus(HttpStatus.CREATED)
    public void migrate(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, @Valid @RequestBody ApplyMigrationRequest req, Authentication a) {
        svc.applyMigration(orgId, projectId, CurrentUser.id(a), id, req);
    }

    @GetMapping("/backups")
    public List<Map<String, Object>> backups(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) { return backups.list(orgId, projectId, CurrentUser.id(a)); }

    @PostMapping("/databases/{id}/backups")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> backup(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { return backups.start(orgId, projectId, CurrentUser.id(a), id); }

    @PostMapping("/backups/{jobId}/restore")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void restore(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID jobId, @RequestParam(defaultValue = "false") boolean confirm, Authentication a) {
        backups.restore(orgId, projectId, CurrentUser.id(a), jobId, confirm);
    }
}
