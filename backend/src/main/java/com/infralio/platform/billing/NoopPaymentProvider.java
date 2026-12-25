package com.infralio.platform.billing;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnMissingBean(value = PaymentProvider.class, ignored = NoopPaymentProvider.class)
public class NoopPaymentProvider implements PaymentProvider {
    @Override public boolean configured() { return false; }
    @Override public String checkoutUrl(UUID orgId, String plan) { throw new UnsupportedOperationException(); }
}
