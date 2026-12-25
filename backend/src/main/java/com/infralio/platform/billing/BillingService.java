package com.infralio.platform.billing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.*;
import com.infralio.platform.org.MembershipService;
import com.infralio.platform.org.Role;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Plans, usage vs quota, and invoices. Overage prices come from infralio.pricing; there is no payment collection (see PaymentProvider). */
@Service
public class BillingService {
    public record ChangePlanRequest(String plan) {}
    public record LineItem(String description, long amountCents) {}
    private final JdbcTemplate jdbc;
    private final MembershipService membership;
    private final PlanPolicy plans;
    private final PaymentProvider payments;
    private final InfralioProperties props;
    private final AuditService audit;
    private final ObjectMapper mapper;

    public BillingService(JdbcTemplate jdbc, MembershipService membership, PlanPolicy plans, PaymentProvider payments, InfralioProperties props, AuditService audit, ObjectMapper mapper) {
        this.jdbc = jdbc; this.membership = membership; this.plans = plans; this.payments = payments; this.props = props; this.audit = audit; this.mapper = mapper;
    }

    /** Pure: base price plus overage for requests and storage beyond plan quotas. */
    public static List<LineItem> lineItems(PlanPolicy.Limits l, long requests, long storageBytes, InfralioProperties.Pricing price) {
        List<LineItem> items = new ArrayList<>();
        items.add(new LineItem(l.plan() + " plan", l.priceCents()));
        if (l.apiRequests() != Long.MAX_VALUE && requests > l.apiRequests() && l.priceCents() > 0)
            items.add(new LineItem("API requests over quota (" + (requests - l.apiRequests()) + ")", Math.round((requests - l.apiRequests()) / 1_000_000.0 * price.perMillionRequestsUsd() * 100)));
        if (l.storageBytes() != Long.MAX_VALUE && storageBytes > l.storageBytes() && l.priceCents() > 0)
            items.add(new LineItem("Storage over quota", Math.round((storageBytes - l.storageBytes()) / (1024.0 * 1024 * 1024) * price.perGbStorageUsd() * 100)));
        return items;
    }

    public Map<String, Object> overview(UUID org, UUID uid) {
        membership.require(org, uid, Role.VIEWER);
        Map<String, Object> sub = Rows.one(jdbc, "SELECT plan, status, current_period_start AS \"periodStart\", current_period_end AS \"periodEnd\" FROM subscriptions WHERE organization_id = ? AND status = 'ACTIVE'", org);
        String plan = sub == null ? plans.initialPlan() : (String) sub.get("plan");
        PlanPolicy.Limits l = PlanPolicy.limits(plan);
        long requests = jdbc.queryForObject("SELECT COALESCE(sum(quantity), 0) FROM usage_records WHERE organization_id = ? AND metric = 'api_requests' AND period_start >= " + UsageService.MONTH_START, Long.class, org);
        long storage = jdbc.queryForObject("SELECT COALESCE(sum(size_bytes), 0) FROM storage_objects WHERE organization_id = ?", Long.class, org);
        long projects = jdbc.queryForObject("SELECT count(*) FROM projects WHERE organization_id = ?", Long.class, org);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("plan", plan);
        out.put("subscription", sub);
        out.put("deploymentMode", props.selfHosted() ? "self-hosted" : "cloud");
        out.put("paymentsConfigured", payments.configured());
        Map<String, Object> limits = new LinkedHashMap<>();   // Map.of rejects the nulls that mean "unlimited"
        limits.put("projects", unlimited(l.projects()));
        limits.put("apiRequests", unlimited(l.apiRequests()));
        limits.put("storageBytes", unlimited(l.storageBytes()));
        out.put("limits", limits);
        out.put("usage", Map.of("projects", projects, "apiRequests", requests, "storageBytes", storage));
        out.put("upcomingInvoice", lineItems(l, requests, storage, props.pricing()).stream().map(i -> Map.of("description", i.description(), "amountCents", i.amountCents())).toList());
        return out;
    }

    private static Object unlimited(long v) { return v >= Integer.MAX_VALUE ? null : v; }

    public List<Map<String, Object>> plans() {
        if (props.selfHosted()) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        for (String p : List.of("FREE", "PRO", "ENTERPRISE")) {
            PlanPolicy.Limits l = PlanPolicy.limits(p);
            out.add(Map.of("plan", p, "priceCents", l.priceCents(), "projects", l.projects(), "apiRequests", l.apiRequests(), "storageBytes", l.storageBytes(), "contactSales", p.equals("ENTERPRISE")));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> changePlan(UUID org, UUID uid, String target) {
        membership.require(org, uid, Role.OWNER);
        if (props.selfHosted()) throw ApiException.conflict("SELF_HOSTED", "Plans do not apply to self-hosted installs");
        if (target == null || !List.of("FREE", "PRO", "ENTERPRISE").contains(target)) throw ApiException.badRequest("UNKNOWN_PLAN", "Unknown plan");
        PlanPolicy.Limits l = PlanPolicy.limits(target);
        String current = jdbc.queryForObject("SELECT plan FROM subscriptions WHERE organization_id = ? AND status = 'ACTIVE'", String.class, org);
        if (current.equals(target)) return overview(org, uid);
        if (l.priceCents() > 0 || target.equals("ENTERPRISE")) {
            if (target.equals("ENTERPRISE")) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "CONTACT_SALES", "Enterprise plans are arranged with sales");
            if (!payments.configured()) throw new ApiException(HttpStatus.NOT_IMPLEMENTED, "PAYMENTS_NOT_CONFIGURED", "No payment provider is configured, so paid plans cannot be activated");
            return Map.of("checkoutUrl", payments.checkoutUrl(org, target));
        }
        long projects = jdbc.queryForObject("SELECT count(*) FROM projects WHERE organization_id = ?", Long.class, org);
        if (projects > l.projects()) throw ApiException.conflict("OVER_QUOTA", "You have " + projects + " projects; " + target + " allows " + l.projects() + ". Delete some first.");
        jdbc.update("UPDATE subscriptions SET plan = ?, quota_projects = ?, quota_api_requests = ?, quota_storage_bytes = ? WHERE organization_id = ? AND status = 'ACTIVE'", target, l.projects(), l.apiRequests(), l.storageBytes(), org);
        audit.record(org, uid, "billing.plan_change", "organization", org.toString(), Map.of("from", current, "to", target));
        return overview(org, uid);
    }

    public List<Map<String, Object>> invoices(UUID org, UUID uid) {
        membership.require(org, uid, Role.ADMIN);
        return Rows.list(jdbc, "SELECT id, period_start AS \"periodStart\", period_end AS \"periodEnd\", plan, amount_cents AS \"amountCents\", line_items AS \"lineItems\", status, created_at AS \"createdAt\" FROM billing_history WHERE organization_id = ? ORDER BY period_start DESC LIMIT 36", org);
    }

    /** First of each month: invoice the month that just ended. Idempotent (unique org+period). */
    @Scheduled(cron = "0 5 2 1 * *", zone = "UTC")
    public void generateInvoices() {
        YearMonth prev = YearMonth.now(ZoneOffset.UTC).minusMonths(1);
        generateFor(prev);
    }

    public int generateFor(YearMonth month) {
        if (props.selfHosted()) return 0;
        Instant start = month.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant(), end = month.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        int n = 0;
        for (Map<String, Object> s : jdbc.queryForList("SELECT organization_id, plan FROM subscriptions WHERE status = 'ACTIVE'")) {
            UUID org = (UUID) s.get("organization_id");
            String plan = (String) s.get("plan");
            try {
                long requests = jdbc.queryForObject("SELECT COALESCE(sum(quantity), 0) FROM usage_records WHERE organization_id = ? AND metric = 'api_requests' AND period_start = ?", Long.class, org, java.sql.Timestamp.from(start));
                long storage = jdbc.queryForObject("SELECT COALESCE(max(quantity), 0) FROM usage_records WHERE organization_id = ? AND metric = 'storage_bytes' AND period_start = ?", Long.class, org, java.sql.Timestamp.from(start));
                List<LineItem> items = lineItems(PlanPolicy.limits(plan), requests, storage, props.pricing());
                long total = items.stream().mapToLong(LineItem::amountCents).sum();
                n += jdbc.update("INSERT INTO billing_history (organization_id, period_start, period_end, plan, amount_cents, line_items, status) VALUES (?, ?, ?, ?, ?, ?::jsonb, ?) ON CONFLICT (organization_id, period_start) DO NOTHING",
                        org, java.sql.Timestamp.from(start), java.sql.Timestamp.from(end), plan, total, mapper.writeValueAsString(items.stream().map(i -> Map.of("description", i.description(), "amountCents", i.amountCents())).toList()), total == 0 ? "PAID" : "OPEN");
            } catch (Exception e) { /* one org's failure must not block the rest */ }
        }
        return n;
    }
}
