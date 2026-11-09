package com.dts.content_builder.adminrevision;

import static com.dts.content_builder.adminrevision.RevisionModel.*;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/content-builder/admin")
public class RevisionController {
    private final RevisionService service;
    public RevisionController(RevisionService service){ this.service=service; }
    private <T> ResponseEntity<T> ok(T value) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value); }
    @GetMapping("/revisions")
    public ResponseEntity<Page<Revision>> list(@RequestParam String resourceType,
        @RequestParam(required=false) String resourceId,@RequestParam(required=false) String status,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ok(service.list(resourceType,resourceId,status,page,size));
    }
    @PostMapping("/revisions")
    public ResponseEntity<Revision> create(@RequestBody CreateRequest request) {return ok(service.create(request));}
    @GetMapping("/revisions/{versionId}")
    public ResponseEntity<Revision> detail(@PathVariable UUID versionId){return ok(service.get(versionId));}
    @PutMapping("/revisions/{versionId}")
    public ResponseEntity<Revision> save(@PathVariable UUID versionId,@RequestBody SaveRequest request){return ok(service.save(versionId,request));}
    @PostMapping("/revisions/{versionId}/validate")
    public ResponseEntity<Validation> validate(@PathVariable UUID versionId,@RequestBody ActionRequest request){return ok(service.validate(versionId,request.expectedRevision()));}
    @PostMapping("/revisions/{versionId}/submit")
    public ResponseEntity<Revision> submit(@PathVariable UUID versionId,@RequestBody ActionRequest request){return ok(service.submit(versionId,request));}
    @PostMapping("/revisions/{versionId}/approve")
    public ResponseEntity<Revision> approve(@PathVariable UUID versionId,@RequestBody ActionRequest request){return ok(service.approve(versionId,request));}
    @PostMapping("/revisions/{versionId}/reject")
    public ResponseEntity<Revision> reject(@PathVariable UUID versionId,@RequestBody ActionRequest request){return ok(service.reject(versionId,request));}
    @GetMapping("/audit-logs")
    public ResponseEntity<Page<Audit>> audit(@RequestParam(required=false) String resourceType,
         @RequestParam(required=false) String resourceId,@RequestParam(required=false) String actorId,
         @RequestParam(required=false) String action,@RequestParam(required=false) String result,
         @RequestParam(required=false) String requestId,@RequestParam(required=false) String from,
         @RequestParam(required=false) String to,@RequestParam(defaultValue="0") int page,
         @RequestParam(defaultValue="20") int size){return ok(service.audit(resourceType,resourceId,actorId,action,result,requestId,from,to,page,size));}
    @GetMapping("/audit-logs/{auditId}")
    public ResponseEntity<Audit> auditDetail(@PathVariable UUID auditId){return ok(service.auditDetail(auditId));}
}
