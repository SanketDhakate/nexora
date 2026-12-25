package com.infralio.platform.billing;

import com.infralio.platform.billing.BillingService.ChangePlanRequest;
import com.infralio.platform.common.CurrentUser;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
public class BillingController {
    private final BillingService svc;
    public BillingController(BillingService svc) { this.svc = svc; }

    @GetMapping("/api/v1/billing/plans") public List<Map<String, Object>> plans() { return svc.plans(); }
    @GetMapping("/api/v1/orgs/{orgId}/billing") public Map<String, Object> overview(@PathVariable UUID orgId, Authentication a) { return svc.overview(orgId, CurrentUser.id(a)); }
    @PutMapping("/api/v1/orgs/{orgId}/billing/plan") public Map<String, Object> change(@PathVariable UUID orgId, @RequestBody ChangePlanRequest r, Authentication a) { return svc.changePlan(orgId, CurrentUser.id(a), r.plan()); }
    @GetMapping("/api/v1/orgs/{orgId}/billing/invoices") public List<Map<String, Object>> invoices(@PathVariable UUID orgId, Authentication a) { return svc.invoices(orgId, CurrentUser.id(a)); }
}
