package com.infralio.platform.databases;

import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.*;
import com.infralio.platform.org.Role;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Logical backups of PostgreSQL connections with pg_dump (custom format) and pg_restore. The backend image ships postgresql-client. */
@Service
public class BackupService {
    private final JdbcTemplate jdbc;
    private final ProjectAccess access;
    private final ConnectionService connections;
    private final AuditService audit;
    private final Path dir;
    private final ExecutorService pool = Executors.newFixedThreadPool(2);

    public BackupService(JdbcTemplate jdbc, ProjectAccess access, ConnectionService connections, AuditService audit, InfralioProperties props) {
        this.jdbc = jdbc;
        this.access = access;
        this.connections = connections;
        this.audit = audit;
        this.dir = Path.of(props.backup().dir()).toAbsolutePath();
    }

    public List<Map<String, Object>> list(UUID orgId, UUID projectId, UUID userId) {
        access.require(orgId, projectId, userId, Role.DEVELOPER);
        return Rows.list(jdbc, "SELECT id, connection_id AS \"connectionId\", status, size_bytes AS \"sizeBytes\", error, created_at AS \"createdAt\", finished_at AS \"finishedAt\" FROM backup_jobs WHERE organization_id = ? AND project_id = ? ORDER BY created_at DESC LIMIT 100", orgId, projectId);
    }

    public Map<String, Object> start(UUID orgId, UUID projectId, UUID userId, UUID connectionId) {
        access.require(orgId, projectId, userId, Role.ADMIN);
        ConnectionSpec s = connections.spec(orgId, projectId, connectionId);
        if (s.engine() != Engine.POSTGRESQL && s.engine() != Engine.PGVECTOR)
            throw ApiException.badRequest("BACKUP_UNSUPPORTED", "Backups are implemented for PostgreSQL connections only");
        UUID jobId = UUID.randomUUID();
        Path file = dir.resolve(projectId.toString()).resolve(jobId + ".dump");
        jdbc.update("INSERT INTO backup_jobs (id, organization_id, project_id, connection_id, location) VALUES (?, ?, ?, ?, ?)", jobId, orgId, projectId, connectionId, file.toString());
        audit.record(orgId, userId, "database.backup", "database_connection", connectionId.toString(), Map.of("job", jobId.toString()));
        pool.submit(() -> run(jobId, file, List.of("pg_dump", "-Fc", "-h", s.host(), "-p", String.valueOf(s.port()), "-U", s.username(), "-d", s.database(), "-f", file.toString()), s, true));
        return Rows.one(jdbc, "SELECT id, status FROM backup_jobs WHERE id = ?", jobId);
    }

    public void restore(UUID orgId, UUID projectId, UUID userId, UUID jobId, boolean confirm) {
        access.require(orgId, projectId, userId, Role.OWNER);
        if (!confirm) throw ApiException.badRequest("CONFIRMATION_REQUIRED", "Restore overwrites existing objects; pass confirm=true");
        Map<String, Object> job = Rows.oneOr404(jdbc, "Backup", "SELECT connection_id AS \"connectionId\", location, status FROM backup_jobs WHERE id = ? AND organization_id = ? AND project_id = ?", jobId, orgId, projectId);
        if (!"SUCCEEDED".equals(job.get("status"))) throw ApiException.conflict("BACKUP_NOT_READY", "Only succeeded backups can be restored");
        ConnectionSpec s = connections.spec(orgId, projectId, (UUID) job.get("connectionId"));
        audit.record(orgId, userId, "database.restore", "backup", jobId.toString(), Map.of());
        UUID restoreJob = UUID.randomUUID();
        jdbc.update("INSERT INTO backup_jobs (id, organization_id, project_id, connection_id, location, status) VALUES (?, ?, ?, ?, ?, 'RUNNING')", restoreJob, orgId, projectId, s.id(), "restore of " + jobId);
        pool.submit(() -> run(restoreJob, Path.of((String) job.get("location")), List.of("pg_restore", "--clean", "--if-exists", "--no-owner", "-h", s.host(), "-p", String.valueOf(s.port()), "-U", s.username(), "-d", s.database(), job.get("location").toString()), s, false));
    }

    private void run(UUID jobId, Path file, List<String> cmd, ConnectionSpec s, boolean produces) {
        try {
            if (produces) Files.createDirectories(file.getParent());
            ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
            pb.environment().put("PGPASSWORD", s.password());       // never on the command line
            pb.environment().put("PGSSLMODE", s.sslMode());
            Process p = pb.start();
            String out = new String(p.getInputStream().readNBytes(4000));
            if (!p.waitFor(30, TimeUnit.MINUTES)) { p.destroyForcibly(); throw new IllegalStateException("timed out"); }
            if (p.exitValue() != 0) throw new IllegalStateException(out.isBlank() ? "exit " + p.exitValue() : out);
            long size = produces ? new File(file.toString()).length() : 0;
            jdbc.update("UPDATE backup_jobs SET status = 'SUCCEEDED', size_bytes = ?, finished_at = now() WHERE id = ?", size, jobId);
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            jdbc.update("UPDATE backup_jobs SET status = 'FAILED', error = ?, finished_at = now() WHERE id = ?", msg.substring(0, Math.min(msg.length(), 480)), jobId);
        }
    }
}
