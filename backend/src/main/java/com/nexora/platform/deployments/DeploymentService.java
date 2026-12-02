package com.nexora.platform.deployments;

import com.nexora.platform.audit.AuditService;
import com.nexora.platform.common.*;
import com.nexora.platform.integrations.IntegrationService;
import com.nexora.platform.org.Role;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deployment lifecycle. NEXORA does not run workloads itself: a deployment is dispatched to the project's CI (GitHub Actions
 * workflow_dispatch / GitLab pipeline) or, with no integration, handed to any external system via a callback URL. The CI reports
 * RUNNING/SUCCEEDED/FAILED back with a one-time-secret callback token. Rollback = a new deployment of an earlier successful version.
 */
@Service
public class DeploymentService {
    public record DeployRequest(UUID environmentId, @NotBlank @Size(max = 80) String version, @Size(max = 64) String commitSha, @Size(max = 200) String ref, UUID integrationId) {}
    public record CallbackRequest(@NotBlank @jakarta.validation.constraints.Pattern(regexp = "RUNNING|SUCCEEDED|FAILED") String status, @Size(max = 20000) String log) {}

    private final JdbcTemplate jdbc;
    private final ProjectAccess access;
    private final AuditService audit;
    private final IntegrationService integrations;
    private final NexoraProperties props;
    private final ApplicationEventPublisher events;

    public DeploymentService(JdbcTemplate jdbc, ProjectAccess access, AuditService audit, IntegrationService integrations, NexoraProperties props, ApplicationEventPublisher events) {
        this.jdbc = jdbc; this.access = access; this.audit = audit; this.integrations = integrations; this.props = props; this.events = events;
    }

    private static final String COLS = "d.id, d.environment_id AS \"environmentId\", e.name AS \"environmentName\", d.version, d.commit_sha AS \"commitSha\", d.ref, d.status, d.rollback_of AS \"rollbackOf\", d.integration_id AS \"integrationId\", d.started_at AS \"startedAt\", d.finished_at AS \"finishedAt\", d.created_at AS \"createdAt\"";
    private static final String FROM = " FROM deployments d LEFT JOIN environments e ON e.id = d.environment_id ";

    public List<Map<String, Object>> environments(UUID org, UUID project, UUID uid) {
        access.require(org, project, uid, Role.VIEWER);
        return Rows.list(jdbc, "SELECT id, name, kind FROM environments WHERE organization_id = ? AND project_id = ? ORDER BY name", org, project);
    }

    public List<Map<String, Object>> list(UUID org, UUID project, UUID uid) {
        access.require(org, project, uid, Role.VIEWER);
        return Rows.list(jdbc, "SELECT " + COLS + FROM + "WHERE d.organization_id = ? AND d.project_id = ? ORDER BY d.created_at DESC LIMIT 100", org, project);
    }

    public Map<String, Object> get(UUID org, UUID project, UUID uid, UUID id) {
        access.require(org, project, uid, Role.VIEWER);
        Map<String, Object> d = new LinkedHashMap<>(Rows.oneOr404(jdbc, "Deployment", "SELECT " + COLS + ", d.log_text AS log" + FROM + "WHERE d.id = ? AND d.organization_id = ? AND d.project_id = ?", id, org, project));
        return d;
    }

    @Transactional
    public Map<String, Object> deploy(UUID org, UUID project, UUID uid, DeployRequest r) {
        access.require(org, project, uid, Role.DEVELOPER);
        if (r.environmentId() != null) {
            Integer n = jdbc.queryForObject("SELECT count(*) FROM environments WHERE id = ? AND organization_id = ? AND project_id = ?", Integer.class, r.environmentId(), org, project);
            if (n == null || n == 0) throw ApiException.notFound("Environment");
            requireProdAdmin(org, project, uid, r.environmentId());
        }
        if (r.integrationId() != null) {
            Integer n = jdbc.queryForObject("SELECT count(*) FROM integrations WHERE id = ? AND organization_id = ?", Integer.class, r.integrationId(), org);
            if (n == null || n == 0) throw ApiException.notFound("Integration");
        }
        return start(org, project, uid, r.environmentId(), r.version().trim(), r.commitSha(), r.ref(), r.integrationId(), null);
    }

    /** Deploying to PRODUCTION needs ADMIN; other environments need DEVELOPER. */
    private void requireProdAdmin(UUID org, UUID project, UUID uid, UUID env) {
        String kind = jdbc.queryForObject("SELECT kind FROM environments WHERE id = ?", String.class, env);
        if ("PRODUCTION".equals(kind)) access.require(org, project, uid, Role.ADMIN);
    }

    private Map<String, Object> start(UUID org, UUID project, UUID uid, UUID env, String version, String sha, String ref, UUID integrationId, UUID rollbackOf) {
        UUID id = UUID.randomUUID();
        String token = "dpl_" + Tokens.random(24);
        jdbc.update("INSERT INTO deployments (id, organization_id, project_id, environment_id, version, commit_sha, ref, status, triggered_by, integration_id, rollback_of, callback_token_hash, started_at) VALUES (?, ?, ?, ?, ?, ?, ?, 'RUNNING', ?, ?, ?, ?, now())",
                id, org, project, env, version, sha, ref, uid, integrationId, rollbackOf, Tokens.sha256Hex(token));
        String callback = props.publicUrl() + "/public/deployments/" + id + "/callback/" + token;
        Map<String, Object> out = new LinkedHashMap<>();
        if (integrationId != null) {
            Map<String, String> inputs = new LinkedHashMap<>();
            inputs.put("deployment_id", id.toString()); inputs.put("version", version); inputs.put("commit_sha", sha == null ? "" : sha);
            inputs.put("callback_url", callback); inputs.put("rollback", rollbackOf == null ? "false" : "true");
            String err = integrations.dispatch(org, integrationId, ref, inputs);
            if (err != null) {
                jdbc.update("UPDATE deployments SET status = 'FAILED', finished_at = now(), log_text = ? WHERE id = ?", "Dispatch failed: " + err, id);
                events.publishEvent(new PlatformEvent(org, project, "deployment.failed", Map.of("deploymentId", id.toString(), "version", version)));
            }
        } else {
            out.put("callbackUrl", callback);   // external system reports status here; shown once
        }
        audit.record(org, uid, rollbackOf == null ? "deployment.create" : "deployment.rollback", "deployment", id.toString(), Map.of("version", version));
        events.publishEvent(new PlatformEvent(org, project, "deployment.started", Map.of("deploymentId", id.toString(), "version", version)));
        out.putAll(Rows.one(jdbc, "SELECT " + COLS + FROM + "WHERE d.id = ?", id));
        return out;
    }

    @Transactional
    public Map<String, Object> rollback(UUID org, UUID project, UUID uid, UUID targetId) {
        access.require(org, project, uid, Role.ADMIN);
        Map<String, Object> t = Rows.oneOr404(jdbc, "Deployment", "SELECT environment_id AS env, version, commit_sha AS sha, ref, integration_id AS integ, status FROM deployments WHERE id = ? AND organization_id = ? AND project_id = ?", targetId, org, project);
        if (!"SUCCEEDED".equals(t.get("status")) && !"ROLLED_BACK".equals(t.get("status"))) throw ApiException.conflict("NOT_ROLLBACK_TARGET", "Only a previously successful deployment can be redeployed");
        return start(org, project, uid, (UUID) t.get("env"), (String) t.get("version"), (String) t.get("sha"), (String) t.get("ref"), (UUID) t.get("integ"), targetId);
    }

    /** Called by CI. The token is the only credential; compared in constant time against the stored hash. Terminal states are final. */
    @Transactional
    public Map<String, Object> callback(UUID id, String token, CallbackRequest r) {
        Map<String, Object> d = Rows.one(jdbc, "SELECT organization_id AS org, project_id AS project, environment_id AS env, version, status, rollback_of AS \"rollbackOf\", callback_token_hash AS hash FROM deployments WHERE id = ? FOR UPDATE", id);
        if (d == null || d.get("hash") == null || !MessageDigest.isEqual(((String) d.get("hash")).getBytes(StandardCharsets.UTF_8), Tokens.sha256Hex(token).getBytes(StandardCharsets.UTF_8))) throw ApiException.notFound("Deployment");
        String cur = (String) d.get("status");
        if (!cur.equals("RUNNING") && !cur.equals("QUEUED")) throw ApiException.conflict("DEPLOYMENT_FINISHED", "Deployment already finished");
        String log = r.log() == null ? "" : r.log();
        boolean terminal = !r.status().equals("RUNNING");
        jdbc.update("UPDATE deployments SET status = ?, log_text = left(log_text || ?, 200000), finished_at = CASE WHEN ? THEN now() ELSE NULL END WHERE id = ?", r.status(), log.isEmpty() ? "" : log + "\n", terminal, id);
        UUID org = (UUID) d.get("org"), project = (UUID) d.get("project");
        if (terminal) {
            if (r.status().equals("SUCCEEDED") && d.get("env") != null && d.get("rollbackOf") != null)   // a successful rollback supersedes later successes
                jdbc.update("UPDATE deployments SET status = 'ROLLED_BACK' WHERE environment_id = ? AND status = 'SUCCEEDED' AND id <> ? AND created_at > (SELECT created_at FROM deployments WHERE id = ?)", d.get("env"), id, d.get("rollbackOf"));
            events.publishEvent(new PlatformEvent(org, project, r.status().equals("SUCCEEDED") ? "deployment.succeeded" : "deployment.failed", Map.of("deploymentId", id.toString(), "version", d.get("version"))));
        }
        return Map.of("status", r.status());
    }

    /** A deployment that never reports back within 60 minutes is failed. */
    @Scheduled(fixedDelay = 120_000)
    public void failStale() {
        jdbc.update("UPDATE deployments SET status = 'FAILED', finished_at = now(), log_text = log_text || 'Timed out waiting for status callback' || E'\\n' WHERE status = 'RUNNING' AND started_at < now() - interval '60 minutes'");
    }

    // ---- domains ----
    public List<Map<String, Object>> domains(UUID org, UUID project, UUID uid) {
        access.require(org, project, uid, Role.VIEWER);
        return Rows.list(jdbc, "SELECT id, hostname, verified, ssl_status AS \"sslStatus\", environment_id AS \"environmentId\", verification_token AS \"verificationToken\", created_at AS \"createdAt\" FROM domains WHERE organization_id = ? AND project_id = ? ORDER BY hostname", org, project);
    }

    static final java.util.regex.Pattern HOST = java.util.regex.Pattern.compile("^(?=.{1,253}$)([a-z0-9]([a-z0-9\\-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");

    public Map<String, Object> addDomain(UUID org, UUID project, UUID uid, String hostname, UUID environmentId) {
        access.require(org, project, uid, Role.ADMIN);
        String h = hostname == null ? "" : hostname.trim().toLowerCase(Locale.ROOT);
        if (!HOST.matcher(h).matches()) throw ApiException.badRequest("INVALID_HOSTNAME", "Enter a valid DNS hostname");
        if (environmentId != null) {
            Integer n = jdbc.queryForObject("SELECT count(*) FROM environments WHERE id = ? AND organization_id = ? AND project_id = ?", Integer.class, environmentId, org, project);
            if (n == null || n == 0) throw ApiException.notFound("Environment");
        }
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("INSERT INTO domains (id, organization_id, project_id, environment_id, hostname, verification_token) VALUES (?, ?, ?, ?, ?, ?)", id, org, project, environmentId, h, "nexora-verify=" + Tokens.random(18));
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw ApiException.conflict("DOMAIN_TAKEN", "This hostname is already registered");
        }
        audit.record(org, uid, "domain.add", "domain", id.toString(), Map.of("hostname", h));
        return Rows.one(jdbc, "SELECT id, hostname, verified, ssl_status AS \"sslStatus\", verification_token AS \"verificationToken\" FROM domains WHERE id = ?", id);
    }

    /** Ownership check: TXT record at _nexora-verify.<hostname> must contain the token. TLS issuance is delegated to the ingress / cert-manager. */
    public Map<String, Object> verifyDomain(UUID org, UUID project, UUID uid, UUID id) {
        access.require(org, project, uid, Role.ADMIN);
        Map<String, Object> d = Rows.oneOr404(jdbc, "Domain", "SELECT hostname, verification_token AS token FROM domains WHERE id = ? AND organization_id = ? AND project_id = ?", id, org, project);
        boolean ok = txtRecords("_nexora-verify." + d.get("hostname")).stream().anyMatch(t -> t.equals(d.get("token")));
        if (ok) jdbc.update("UPDATE domains SET verified = TRUE, ssl_status = 'VERIFIED' WHERE id = ?", id);
        return Map.of("verified", ok, "expectedRecord", "_nexora-verify." + d.get("hostname") + " TXT " + d.get("token"));
    }

    static List<String> txtRecords(String name) {
        List<String> out = new ArrayList<>();
        try {
            Hashtable<String, String> env = new Hashtable<>();
            env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
            env.put("com.sun.jndi.dns.timeout.initial", "3000");
            env.put("com.sun.jndi.dns.timeout.retries", "1");
            var ctx = new javax.naming.directory.InitialDirContext(env);
            var attr = ctx.getAttributes(name, new String[]{"TXT"}).get("TXT");
            if (attr != null) for (var e = attr.getAll(); e.hasMore(); ) out.add(String.valueOf(e.next()).replace("\"", "").trim());
        } catch (javax.naming.NamingException ignored) { /* NXDOMAIN or timeout => unverified */ }
        return out;
    }

    public void deleteDomain(UUID org, UUID project, UUID uid, UUID id) {
        access.require(org, project, uid, Role.ADMIN);
        if (jdbc.update("DELETE FROM domains WHERE id = ? AND organization_id = ? AND project_id = ?", id, org, project) == 0) throw ApiException.notFound("Domain");
    }
}
