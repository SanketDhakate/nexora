package com.infralio.platform.project;

import com.infralio.platform.common.CurrentUser;
import com.infralio.platform.project.ProjectDtos.*;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/orgs/{orgId}/projects")
public class ProjectController {
    private final ProjectService service;

    public ProjectController(ProjectService service) { this.service = service; }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ProjectView create(@PathVariable UUID orgId, @Valid @RequestBody CreateProjectRequest req, Authentication auth) {
        return service.create(orgId, CurrentUser.id(auth), req);
    }

    @GetMapping
    public List<ProjectView> list(@PathVariable UUID orgId, Authentication auth) { return service.list(orgId, CurrentUser.id(auth)); }

    @GetMapping("/{projectId}")
    public ProjectView get(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication auth) {
        return service.get(orgId, projectId, CurrentUser.id(auth));
    }

    @PutMapping("/{projectId}")
    public ProjectView update(@PathVariable UUID orgId, @PathVariable UUID projectId,
                              @Valid @RequestBody UpdateProjectRequest req, Authentication auth) {
        return service.update(orgId, projectId, CurrentUser.id(auth), req);
    }

    @DeleteMapping("/{projectId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication auth) {
        service.delete(orgId, projectId, CurrentUser.id(auth));
    }
}
