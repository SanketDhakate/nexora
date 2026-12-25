package com.infralio.platform.billing;

import static org.junit.jupiter.api.Assertions.*;

import com.infralio.platform.common.InfralioProperties;
import com.infralio.platform.common.PlanPolicy;
import org.junit.jupiter.api.Test;

class BillingServiceTest {
    private static final InfralioProperties.Pricing PRICE = new InfralioProperties.Pricing(2.0, 0.10, 1.0);
    private static final long GIB = 1024L * 1024 * 1024;

    @Test
    void freePlanNeverBillsOverage() {
        var items = BillingService.lineItems(PlanPolicy.limits("FREE"), 999_999_999L, 50 * GIB, PRICE);
        assertEquals(1, items.size());
        assertEquals(0, items.get(0).amountCents());
    }

    @Test
    void proPlanBillsBasePlusOverage() {
        var l = PlanPolicy.limits("PRO");
        var items = BillingService.lineItems(l, l.apiRequests() + 3_000_000L, l.storageBytes() + 10 * GIB, PRICE);
        assertEquals(3, items.size());
        assertEquals(2900, items.get(0).amountCents());
        assertEquals(600, items.get(1).amountCents());   // 3M requests * $2/M
        assertEquals(100, items.get(2).amountCents());   // 10 GiB * $0.10
        assertEquals(2, BillingService.lineItems(l, l.apiRequests() + 1_000_000L, 0, PRICE).size() == 2 ? 2 : 0);
    }

    @Test
    void selfHostedIsUnlimitedAndFree() {
        var items = BillingService.lineItems(PlanPolicy.limits("SELF_HOSTED"), Long.MAX_VALUE - 1, Long.MAX_VALUE - 1, PRICE);
        assertEquals(1, items.size());
        assertEquals(0, items.get(0).amountCents());
    }
}
