package com.infralio.platform.billing;

import java.util.UUID;

/** Seam for a payment processor (Stripe etc.). No processor is bundled: paid upgrades are unavailable until one is implemented. */
public interface PaymentProvider {
    boolean configured();
    /** Returns a hosted-checkout URL for the plan. */
    String checkoutUrl(UUID orgId, String plan);
}
