package com.infralio.platform.common;

import java.util.Map;
import java.util.UUID;

/** Internal domain event. Listeners: webhooks (outbound), workflows (event triggers), realtime ("events" channel). */
public record PlatformEvent(UUID orgId, UUID projectId, String name, Map<String, Object> payload) {}
