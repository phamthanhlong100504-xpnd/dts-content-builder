package com.dts.content_builder.guide;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import static com.dts.content_builder.guide.GuideModel.*;

@RestController
@RequestMapping("/api/v1/content-builder/simulation-guide")
public class GuideController {
    private final GuideService service;
    public GuideController(GuideService service) { this.service=service; }
    private <T>ResponseEntity<T> response(T body) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body); }
    @PreAuthorize("hasAuthority('PERM_simulations:read')")
    @GetMapping("/current") public ResponseEntity<Current> current(@RequestParam String licenseClass,@RequestParam(required=false) String bankVersion,@RequestParam(required=false) String userId) { return response(service.current(licenseClass,bankVersion,userId)); }
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-guides:read')")
    @GetMapping("/admin") public ResponseEntity<Admin> admin() { return response(service.admin()); }
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-guides:read')")
    @GetMapping("/admin/preview") public ResponseEntity<Revision> preview() { return response(service.admin().preview()); }
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-guides:update')")
    @PutMapping("/admin/draft") public ResponseEntity<Admin> save(@RequestBody JsonNode request) { return response(service.save(request)); }
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-guides:publish')")
    @PostMapping("/admin/publish") public ResponseEntity<Admin> publish(@RequestBody JsonNode request) { return response(service.publish(request)); }
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-guides:read')")
    @GetMapping("/admin/versions") public ResponseEntity<History> history() { return response(service.history()); }
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('PERM_simulation-guides:read')")
    @GetMapping("/admin/versions/{revision}") public ResponseEntity<Revision> version(@PathVariable long revision) { return response(service.version(revision)); }
}
