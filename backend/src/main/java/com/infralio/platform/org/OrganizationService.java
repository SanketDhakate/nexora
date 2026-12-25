package com.infralio.platform.org;

import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.ApiException;
import com.infralio.platform.common.PlanPolicy;
import com.infralio.platform.common.Slugs;
import com.infralio.platform.identity.User;
import com.infralio.platform.identity.UserRepository;
import com.infralio.platform.org.OrgDtos.*;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrganizationService {
    private final OrganizationRepository orgs;
    private final OrganizationMemberRepository members;
    private final MembershipService membership;
    private final UserRepository users;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final PlanPolicy plans;

    public OrganizationService(OrganizationRepository orgs, OrganizationMemberRepository members, MembershipService membership,
                               UserRepository users, AuditService audit, JdbcTemplate jdbc, PlanPolicy plans) {
        this.plans = plans;
        this.orgs = orgs;
        this.members = members;
        this.membership = membership;
        this.users = users;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    @Transactional
    public OrgView create(UUID userId, CreateOrgRequest req) {
        String slug = req.slug() != null && !req.slug().isBlank() ? req.slug() : Slugs.from(req.name());
        if (!Slugs.isValid(slug)) throw ApiException.badRequest("INVALID_SLUG", "Could not derive a valid slug; provide one explicitly");
        if (orgs.existsBySlug(slug)) throw ApiException.conflict("SLUG_TAKEN", "Organization slug is already in use");
        Organization org = orgs.saveAndFlush(new Organization(req.name().trim(), slug, userId));
        members.save(new OrganizationMember(org.getId(), userId, Role.OWNER));
        PlanPolicy.Limits lim = PlanPolicy.limits(plans.initialPlan());
        jdbc.update("INSERT INTO subscriptions (organization_id, plan, quota_projects, quota_api_requests, quota_storage_bytes) VALUES (?, ?, ?, ?, ?)",
                org.getId(), lim.plan(), lim.projects(), lim.apiRequests(), lim.storageBytes());
        audit.record(org.getId(), userId, "org.create", "organization", org.getId().toString(), Map.of("slug", slug));
        return new OrgView(org.getId(), org.getName(), org.getSlug(), Role.OWNER, org.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public List<OrgView> listForUser(UUID userId) {
        List<OrganizationMember> mine = members.findByUser(userId);
        Map<UUID, Role> roles = new java.util.HashMap<>();
        mine.forEach(m -> roles.put(m.getId().getOrganizationId(), m.getRole()));
        return orgs.findAllById(roles.keySet()).stream()
                .map(o -> new OrgView(o.getId(), o.getName(), o.getSlug(), roles.get(o.getId()), o.getCreatedAt()))
                .sorted(java.util.Comparator.comparing(OrgView::name, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    @Transactional(readOnly = true)
    public OrgView get(UUID orgId, UUID userId) {
        Role role = membership.require(orgId, userId, Role.VIEWER);
        Organization o = orgs.findById(orgId).orElseThrow(() -> ApiException.notFound("Organization"));
        return new OrgView(o.getId(), o.getName(), o.getSlug(), role, o.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public List<MemberView> listMembers(UUID orgId, UUID userId) {
        membership.require(orgId, userId, Role.VIEWER);
        return jdbc.query("""
                SELECT u.id, u.email, u.display_name, m.role, m.created_at
                FROM organization_members m JOIN users u ON u.id = m.user_id
                WHERE m.organization_id = ? ORDER BY u.email""",
                (rs, i) -> new MemberView(rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("display_name"),
                        Role.valueOf(rs.getString("role")), rs.getObject("created_at", java.time.OffsetDateTime.class).toInstant()),
                orgId);
    }

    @Transactional
    public void addMember(UUID orgId, UUID actorId, AddMemberRequest req) {
        Role actorRole = membership.require(orgId, actorId, Role.ADMIN);
        requireCanGrant(actorRole, req.role());
        User target = users.findByEmail(req.email().trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> ApiException.notFound("User"));
        if (members.existsById(new OrganizationMemberId(orgId, target.getId())))
            throw ApiException.conflict("ALREADY_MEMBER", "User is already a member");
        members.save(new OrganizationMember(orgId, target.getId(), req.role()));
        audit.record(orgId, actorId, "org.member_add", "user", target.getId().toString(), Map.of("role", req.role().name()));
    }

    @Transactional
    public void changeRole(UUID orgId, UUID actorId, UUID targetId, Role newRole) {
        Role actorRole = membership.require(orgId, actorId, Role.ADMIN);
        OrganizationMember target = members.findById(new OrganizationMemberId(orgId, targetId))
                .orElseThrow(() -> ApiException.notFound("Member"));
        requireCanGrant(actorRole, newRole);
        requireCanGrant(actorRole, target.getRole());   // admins cannot touch owners/admins
        guardLastOwner(orgId, target, newRole);
        target.setRole(newRole);
        members.save(target);
        audit.record(orgId, actorId, "org.member_role_change", "user", targetId.toString(), Map.of("role", newRole.name()));
    }

    @Transactional
    public void removeMember(UUID orgId, UUID actorId, UUID targetId) {
        boolean self = actorId.equals(targetId);
        Role actorRole = membership.require(orgId, actorId, self ? Role.VIEWER : Role.ADMIN);
        OrganizationMember target = members.findById(new OrganizationMemberId(orgId, targetId))
                .orElseThrow(() -> ApiException.notFound("Member"));
        if (!self) requireCanGrant(actorRole, target.getRole());
        guardLastOwner(orgId, target, null);
        members.delete(target);
        audit.record(orgId, actorId, "org.member_remove", "user", targetId.toString(), Map.of());
    }

    /** Only owners may grant/alter OWNER or ADMIN; admins manage DEVELOPER and VIEWER. */
    private static void requireCanGrant(Role actor, Role subject) {
        if (subject.atLeast(Role.ADMIN) && actor != Role.OWNER) throw ApiException.forbidden();
    }

    private void guardLastOwner(UUID orgId, OrganizationMember target, Role newRole) {
        if (target.getRole() == Role.OWNER && newRole != Role.OWNER && members.countOwners(orgId) <= 1)
            throw ApiException.conflict("LAST_OWNER", "An organization must keep at least one owner");
    }
}
