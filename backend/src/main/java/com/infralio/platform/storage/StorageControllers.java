package com.infralio.platform.storage;

import com.infralio.platform.common.*;
import com.infralio.platform.gateway.ApiKeyAuthFilter;
import com.infralio.platform.gateway.ApiPrincipal;
import com.infralio.platform.org.Role;
import java.io.IOException;
import java.util.*;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
public class StorageControllers {
    public record SignRequest(String key, Integer expiresInSeconds) {}
    private static final Set<String> INLINE_SAFE = Set.of("image/png", "image/jpeg", "image/gif", "image/webp", "application/pdf", "text/plain", "application/json");
    private final StorageService svc;
    private final ProjectAccess access;

    public StorageControllers(StorageService svc, ProjectAccess access) { this.svc = svc; this.access = access; }

    // ---- data plane (API key) ----
    @PostMapping("/data/v1/storage/objects")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> upload(@RequestParam String key, @RequestPart("file") MultipartFile file, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) throws IOException {
        p.require("storage:write");
        return svc.upload(p.orgId(), p.projectId(), key, file.getInputStream(), file.getSize(), file.getContentType());
    }

    @GetMapping("/data/v1/storage/objects")
    public List<Map<String, Object>> list(@RequestParam(required = false) String prefix, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) {
        p.require("storage:read");
        return svc.list(p.orgId(), p.projectId(), prefix);
    }

    @GetMapping("/data/v1/storage/object")
    public ResponseEntity<InputStreamResource> download(@RequestParam String key, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) {
        p.require("storage:read");
        return respond(svc.download(p.orgId(), p.projectId(), key));
    }

    @DeleteMapping("/data/v1/storage/object")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@RequestParam String key, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) {
        p.require("storage:write");
        svc.delete(p.orgId(), p.projectId(), key);
    }

    @PostMapping("/data/v1/storage/signed-url")
    public Map<String, Object> sign(@RequestBody SignRequest req, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) {
        p.require("storage:read");
        return svc.signedUrl(p.orgId(), p.projectId(), req.key(), req.expiresInSeconds() == null ? 3600 : req.expiresInSeconds());
    }

    // ---- console (JWT) ----
    private static final String C = "/api/v1/orgs/{orgId}/projects/{projectId}/storage";

    @GetMapping(C + "/objects")
    public List<Map<String, Object>> cList(@PathVariable UUID orgId, @PathVariable UUID projectId, @RequestParam(required = false) String prefix, Authentication a) {
        access.require(orgId, projectId, CurrentUser.id(a), Role.VIEWER);
        return svc.list(orgId, projectId, prefix);
    }

    @PostMapping(C + "/objects")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> cUpload(@PathVariable UUID orgId, @PathVariable UUID projectId, @RequestParam String key, @RequestPart("file") MultipartFile file, Authentication a) throws IOException {
        access.require(orgId, projectId, CurrentUser.id(a), Role.DEVELOPER);
        return svc.upload(orgId, projectId, key, file.getInputStream(), file.getSize(), file.getContentType());
    }

    @GetMapping(C + "/object")
    public ResponseEntity<InputStreamResource> cDownload(@PathVariable UUID orgId, @PathVariable UUID projectId, @RequestParam String key, Authentication a) {
        access.require(orgId, projectId, CurrentUser.id(a), Role.VIEWER);
        return respond(svc.download(orgId, projectId, key));
    }

    @DeleteMapping(C + "/object")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cDelete(@PathVariable UUID orgId, @PathVariable UUID projectId, @RequestParam String key, Authentication a) {
        access.require(orgId, projectId, CurrentUser.id(a), Role.DEVELOPER);
        svc.delete(orgId, projectId, key);
    }

    @PostMapping(C + "/signed-url")
    public Map<String, Object> cSign(@PathVariable UUID orgId, @PathVariable UUID projectId, @RequestBody SignRequest req, Authentication a) {
        access.require(orgId, projectId, CurrentUser.id(a), Role.DEVELOPER);
        return svc.signedUrl(orgId, projectId, req.key(), req.expiresInSeconds() == null ? 3600 : req.expiresInSeconds());
    }

    // ---- public signed download ----
    @GetMapping("/public/storage/{projectId}")
    public ResponseEntity<InputStreamResource> signed(@PathVariable UUID projectId, @RequestParam String key, @RequestParam long exp, @RequestParam String sig) {
        return respond(svc.downloadSigned(projectId, key, exp, sig));
    }

    /** Uploaded content is untrusted: always nosniff, attachment unless the type is on a small inert allow-list. */
    private static ResponseEntity<InputStreamResource> respond(StorageService.Download d) {
        String ct = d.contentType() == null ? "application/octet-stream" : d.contentType().toLowerCase(Locale.ROOT).split(";")[0].trim();
        boolean inline = INLINE_SAFE.contains(ct);
        String name = d.key().substring(d.key().lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._-]", "_");
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(inline ? ct : "application/octet-stream"))
                .contentLength(d.size())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .header(HttpHeaders.CONTENT_DISPOSITION, (inline ? "inline" : "attachment") + "; filename=\"" + name + "\"")
                .body(new InputStreamResource(d.stream()));
    }
}
