package com.infralio.platform.org;

import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.CurrentUser;
import com.infralio.platform.org.OrgDtos.*;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/orgs")
public class OrganizationController {
    private final OrganizationService service;
    private final MembershipService membership;
    private final AuditService audit;

    public OrganizationController(OrganizationService service, MembershipService membership, AuditService audit) {
        this.service = service;
        this.membership = membership;
        this.audit = audit;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OrgView create(@Valid @RequestBody CreateOrgRequest req, Authentication auth) {
        return service.create(CurrentUser.id(auth), req);
    }

    @GetMapping
    public List<OrgView> list(Authentication auth) { return service.listForUser(CurrentUser.id(auth)); }

    @GetMapping("/{orgId}")
    public OrgView get(@PathVariable UUID orgId, Authentication auth) { return service.get(orgId, CurrentUser.id(auth)); }

    @GetMapping("/{orgId}/members")
    public List<MemberView> members(@PathVariable UUID orgId, Authentication auth) {
        return service.listMembers(orgId, CurrentUser.id(auth));
    }

    @PostMapping("/{orgId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    public void addMember(@PathVariable UUID orgId, @Valid @RequestBody AddMemberRequest req, Authentication auth) {
        service.addMember(orgId, CurrentUser.id(auth), req);
    }

    @PatchMapping("/{orgId}/members/{userId}")
    public void changeRole(@PathVariable UUID orgId, @PathVariable UUID userId, @Valid @RequestBody ChangeRoleRequest req, Authentication auth) {
        service.changeRole(orgId, CurrentUser.id(auth), userId, req.role());
    }

    @DeleteMapping("/{orgId}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable UUID orgId, @PathVariable UUID userId, Authentication auth) {
        service.removeMember(orgId, CurrentUser.id(auth), userId);
    }

    @GetMapping("/{orgId}/audit-logs")
    public List<AuditService.AuditEntry> audit(@PathVariable UUID orgId, @RequestParam(defaultValue = "50") int limit, Authentication auth) {
        membership.require(orgId, CurrentUser.id(auth), Role.ADMIN);
        return audit.recent(orgId, limit);
    }
}
