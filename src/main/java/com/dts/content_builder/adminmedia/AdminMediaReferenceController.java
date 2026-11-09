package com.dts.content_builder.adminmedia;

import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Read-only Content Builder usage report; cannot authorize media retirement. */
@RestController
@RequestMapping("/api/v1/content-builder/admin/media-references")
public class AdminMediaReferenceController {
    private final AdminMediaReferenceService service;
    public AdminMediaReferenceController(AdminMediaReferenceService service) {
        this.service = service;
    }
    @GetMapping("/{mediaId}")
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_media:read')")
    public ResponseEntity<AdminMediaReferenceService.ReferenceReport> get(@PathVariable UUID mediaId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.inspect(mediaId));
    }
}
