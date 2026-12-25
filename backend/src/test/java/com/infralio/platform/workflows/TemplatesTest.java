package com.infralio.platform.workflows;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class TemplatesTest {
    private final ObjectMapper m = new ObjectMapper();

    @Test
    void rendersNestedPathsAndMissingAsEmpty() throws Exception {
        var ctx = m.readTree("{\"trigger\":{\"user\":{\"email\":\"a@b.c\"},\"n\":3},\"steps\":{\"0\":{\"status\":200}}}");
        assertEquals("hi a@b.c #3 / 200 / [] end", Templates.render("hi {{trigger.user.email}} #{{ trigger.n }} / {{steps.0.status}} / [{{nope.x}}] end", ctx));
    }

    @Test
    void objectsRenderAsJsonAndNoExpressionsAreEvaluated() throws Exception {
        var ctx = m.readTree("{\"trigger\":{\"o\":{\"k\":1}}}");
        assertEquals("{\"k\":1}", Templates.render("{{trigger.o}}", ctx));
        assertEquals("{{ 1+1 }}", Templates.render("{{ 1+1 }}", ctx));
        assertEquals("$1 \\ x", Templates.render("$1 \\ {{trigger.zzz}}x", ctx));
    }

    @Test
    void renderTreeRecursesIntoObjectsAndArraysOnly() throws Exception {
        var ctx = m.readTree("{\"trigger\":{\"v\":\"X\"}}");
        var out = Templates.renderTree(m.readTree("{\"a\":\"{{trigger.v}}\",\"b\":[\"{{trigger.v}}\",5],\"c\":true}"), ctx, m);
        assertEquals("{\"a\":\"X\",\"b\":[\"X\",5],\"c\":true}", out.toString());
    }
}
