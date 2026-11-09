package com.dts.content_builder.admincontent;

import static com.dts.content_builder.admincontent.AdminContentModel.*;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** One admin-only editorial contract. Never promotes content to PUBLISHED. */
@RestController
@RequestMapping("/api/v1/content-builder/admin/editor")
public class AdminContentController {
    private final AdminContentService service;
    private final AdminSourceCreationService sourceCreation;
    public AdminContentController(AdminContentService service,AdminSourceCreationService sourceCreation){
        this.service=service;this.sourceCreation=sourceCreation;
    }
    private <T> ResponseEntity<T> ok(T value){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
    /** Creates a new source, always DRAFT; does not publish, replace or activate learner data. */
    @PostMapping("/{kind}/sources")
    public ResponseEntity<AdminSourceCreationModel.Created> createSource(
            @PathVariable String kind,@RequestBody AdminSourceCreationModel.Request request){
        return ok(sourceCreation.create(kind,request));
    }
    @GetMapping("/{kind}")
    public ResponseEntity<Page> list(@PathVariable String kind,@RequestParam(required=false) String status,
        @RequestParam(required=false) String keyword,@RequestParam(defaultValue="0") int page,
        @RequestParam(defaultValue="20") int size){return ok(service.list(kind,status,keyword,page,size));}
    @GetMapping("/{kind}/{sourceId}")
    public ResponseEntity<Item> source(@PathVariable String kind,@PathVariable UUID sourceId){return ok(service.source(kind,sourceId));}
    @PostMapping("/{kind}/{sourceId}/clone-draft")
    public ResponseEntity<Draft> clone(@PathVariable String kind,@PathVariable UUID sourceId,@RequestBody Clone request){return ok(service.cloneDraft(kind,sourceId,request));}
    /** Read only: locate earlier drafts without cloning or mutating a published source. */
    @GetMapping("/drafts/{kind}")
    public ResponseEntity<DraftPage> drafts(@PathVariable String kind,
          @RequestParam(required=false) String state,
          @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ok(service.listDrafts(kind,state,page,size));
    }
    @GetMapping("/drafts/{kind}/{draftId}")
    public ResponseEntity<Draft> draft(@PathVariable String kind,@PathVariable UUID draftId){return ok(service.draft(kind,draftId));}
    @PatchMapping("/drafts/{kind}/{draftId}")
    public ResponseEntity<Draft> patch(@PathVariable String kind,@PathVariable UUID draftId,@RequestBody Patch request){return ok(service.patch(kind,draftId,request));}
    @PostMapping("/drafts/{kind}/{draftId}/validate")
    public ResponseEntity<Validation> validate(@PathVariable String kind,@PathVariable UUID draftId,@RequestBody Validate request){return ok(service.validate(kind,draftId,request));}
    @GetMapping("/{kind}/bank-check")
    public ResponseEntity<BankCheck> bankCheck(@PathVariable String kind,@RequestParam String bankVersion){return ok(service.bankCheck(kind,bankVersion));}
    @GetMapping("/drafts/{kind}/{draftId}/audit")
    public ResponseEntity<List<Audit>> audit(@PathVariable String kind,@PathVariable UUID draftId){return ok(service.audit(kind,draftId));}
}
