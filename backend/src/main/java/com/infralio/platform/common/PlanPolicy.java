package com.infralio.platform.common;

import org.springframework.stereotype.Component;

/** Plan catalogue + the only place that knows cloud vs self-hosted licensing behaviour. */
@Component
public class PlanPolicy {
    public record Limits(String plan, int projects, long apiRequests, long storageBytes, long priceCents) {}
    private static final long GIB = 1024L * 1024 * 1024;
    private final InfralioProperties props;

    public PlanPolicy(InfralioProperties props) { this.props = props; }

    public String initialPlan() { return props.selfHosted() ? "SELF_HOSTED" : "FREE"; }

    public static Limits limits(String plan) {
        return switch (plan) {
            case "FREE" -> new Limits("FREE", 3, 100_000L, GIB, 0);
            case "PRO" -> new Limits("PRO", 50, 10_000_000L, 100 * GIB, 2900);
            case "ENTERPRISE" -> new Limits("ENTERPRISE", 10_000, 1_000_000_000L, 10_000 * GIB, 0);
            case "SELF_HOSTED" -> new Limits("SELF_HOSTED", Integer.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, 0);
            default -> throw ApiException.badRequest("UNKNOWN_PLAN", "Unknown plan " + plan);
        };
    }
}
