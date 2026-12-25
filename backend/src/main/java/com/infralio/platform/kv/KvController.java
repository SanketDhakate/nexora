package com.infralio.platform.kv;

import com.infralio.platform.common.ApiException;
import com.infralio.platform.common.UsageService;
import com.infralio.platform.gateway.ApiKeyAuthFilter;
import com.infralio.platform.gateway.ApiPrincipal;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/data/v1/cache")
public class KvController {
    public record PutRequest(String value, Integer ttlSeconds) {}
    private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9:_.\\-]{1,200}$");
    private final KvStore store;
    private final UsageService usage;

    public KvController(KvStore store, UsageService usage) { this.store = store; this.usage = usage; }

    private static String key(String k) {
        if (!KEY.matcher(k).matches()) throw ApiException.badRequest("INVALID_KEY", "Key must match [A-Za-z0-9:_.-]{1,200}");
        return k;
    }

    @GetMapping("/{key}")
    public Map<String, Object> get(@PathVariable String key, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) {
        p.require("cache:read");
        String v = store.get(p.projectId(), key(key));
        usage.add(p.orgId(), p.projectId(), v == null ? "cache_misses" : "cache_hits", 1);
        if (v == null) throw ApiException.notFound("Key");
        return Map.of("key", key, "value", v);
    }

    @PutMapping("/{key}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void put(@PathVariable String key, @RequestBody PutRequest body, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) {
        p.require("cache:write");
        if (body.value() == null) throw ApiException.badRequest("VALUE_REQUIRED", "value is required");
        if (body.value().length() > 1_000_000) throw ApiException.badRequest("VALUE_TOO_LARGE", "Maximum value size is 1,000,000 characters");
        if (body.ttlSeconds() != null && (body.ttlSeconds() < 0 || body.ttlSeconds() > 31_536_000)) throw ApiException.badRequest("INVALID_TTL", "ttlSeconds out of range");
        store.put(p.projectId(), key(key), body.value(), body.ttlSeconds());
    }

    @DeleteMapping("/{key}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String key, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) {
        p.require("cache:write");
        store.delete(p.projectId(), key(key));
    }
}
