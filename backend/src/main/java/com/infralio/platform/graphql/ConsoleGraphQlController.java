package com.infralio.platform.graphql;

import com.infralio.platform.common.*;
import com.infralio.platform.org.MembershipService;
import com.infralio.platform.org.Role;
import java.util.*;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;

/** Read-only GraphQL view of the console API at /graphql (same JWT auth and membership checks as REST). */
@Controller
public class ConsoleGraphQlController {
    private final JdbcTemplate jdbc;
    private final MembershipService membership;
    public ConsoleGraphQlController(JdbcTemplate jdbc, MembershipService membership) { this.jdbc = jdbc; this.membership = membership; }

    private static UUID uid() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return CurrentUser.id(a);
    }

    @QueryMapping
    public Map<String, Object> me() { return Rows.one(jdbc, "SELECT id, email, display_name AS \"displayName\" FROM users WHERE id = ?", uid()); }

    @QueryMapping
    public List<Map<String, Object>> organizations() {
        return Rows.list(jdbc, "SELECT o.id, o.name, o.slug, m.role FROM organizations o JOIN organization_members m ON m.organization_id = o.id WHERE m.user_id = ? ORDER BY o.name", uid());
    }

    @QueryMapping
    public List<Map<String, Object>> projects(@Argument UUID organizationId) {
        membership.require(organizationId, uid(), Role.VIEWER);
        return Rows.list(jdbc, "SELECT id, name, slug, description FROM projects WHERE organization_id = ? ORDER BY name", organizationId);
    }

    @QueryMapping
    public Map<String, Object> usage(@Argument UUID organizationId) {
        membership.require(organizationId, uid(), Role.VIEWER);
        return Rows.one(jdbc, """
                SELECT COALESCE((SELECT sum(quantity) FROM usage_records WHERE organization_id = ? AND metric = 'api_requests' AND period_start >= """ + UsageService.MONTH_START + """
                ), 0) AS "apiRequests",
                COALESCE((SELECT sum(size_bytes) FROM storage_objects WHERE organization_id = ?), 0) AS "storageBytes",
                (SELECT count(*) FROM projects WHERE organization_id = ?)::int AS projects""", organizationId, organizationId, organizationId);
    }
}
