package com.infralio.platform.workflows;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** {{trigger.user.email}} / {{steps.0.status}} lookups into the execution context. Missing paths render as empty; no expressions, no code. */
public final class Templates {
    private static final Pattern VAR = Pattern.compile("\\{\\{\\s*([A-Za-z0-9_.\\-]{1,100})\\s*}}");
    private Templates() {}

    public static String render(String template, JsonNode ctx) {
        if (template == null) return null;
        Matcher m = VAR.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            JsonNode v = ctx.at("/" + m.group(1).replace('.', '/'));
            String s = v.isMissingNode() || v.isNull() ? "" : v.isValueNode() ? v.asText() : v.toString();
            m.appendReplacement(sb, Matcher.quoteReplacement(s));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public static JsonNode renderTree(JsonNode node, JsonNode ctx, com.fasterxml.jackson.databind.ObjectMapper mapper) {
        if (node == null) return null;
        if (node.isTextual()) return mapper.getNodeFactory().textNode(render(node.asText(), ctx));
        if (node.isObject()) {
            var out = mapper.createObjectNode();
            node.fields().forEachRemaining(e -> out.set(e.getKey(), renderTree(e.getValue(), ctx, mapper)));
            return out;
        }
        if (node.isArray()) {
            var out = mapper.createArrayNode();
            node.forEach(n -> out.add(renderTree(n, ctx, mapper)));
            return out;
        }
        return node;
    }
}
