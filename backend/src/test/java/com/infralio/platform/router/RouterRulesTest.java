package com.infralio.platform.router;

import static org.junit.jupiter.api.Assertions.*;

import com.infralio.platform.router.RouterService.Rule;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RouterRulesTest {
    private static Rule rule(String name, String op, String pattern) { return new Rule(UUID.randomUUID(), name, 100, op, pattern, UUID.randomUUID(), null, 0, 5000); }

    @Test
    void globSemantics() {
        assertTrue(RouterService.globMatches("*", "anything"));
        assertTrue(RouterService.globMatches("orders*", "orders_2024"));
        assertTrue(RouterService.globMatches("user?", "users"));
        assertFalse(RouterService.globMatches("user?", "userss"));
        assertFalse(RouterService.globMatches("orders", "orders_2024"));
        assertTrue(RouterService.globMatches("a.b*", "a.bc"));
        assertFalse(RouterService.globMatches("a.b", "axb"));   // '.' is literal
    }

    @Test
    void firstMatchingRuleWinsAndOperationIsHonoured() {
        Rule readReplica = rule("replica", "READ", "orders*");
        Rule writer = rule("writer", "WRITE", "*");
        Rule any = rule("any", "ANY", "*");
        List<Rule> rules = List.of(readReplica, writer, any);
        assertEquals("replica", RouterService.match(rules, "orders", true).orElseThrow().name());
        assertEquals("writer", RouterService.match(rules, "orders", false).orElseThrow().name());
        assertEquals("any", RouterService.match(rules, "users", true).orElseThrow().name());
        assertTrue(RouterService.match(List.of(readReplica), "orders", false).isEmpty());
    }
}
