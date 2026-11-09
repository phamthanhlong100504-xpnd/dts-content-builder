package com.dts.content_builder.admintheory;

import static com.dts.content_builder.admintheory.TheoryBankModel.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Official bank APIs: never expose internal import endpoints to browser clients. */
@RestController
@RequestMapping("/api/v1/content-builder/admin")
public class TheoryBankController {
    private final TheoryBankService service;
    public TheoryBankController(TheoryBankService service){this.service=service;}
    private <T> ResponseEntity<T> ok(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
    @GetMapping("/theory-banks")
    public ResponseEntity<List<Version>> versions(){return ok(service.versions());}
    @GetMapping("/theory-banks/{bankVersion}/questions")
    public ResponseEntity<Page<Item>> list(@PathVariable String bankVersion,
         @RequestParam(required=false) String keyword,@RequestParam(required=false) Integer chapterId,
         @RequestParam(required=false) String licenseClass,@RequestParam(required=false) Boolean isCritical,
         @RequestParam(required=false) Boolean hasMedia,
         @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){
        return ok(service.list(bankVersion,keyword,chapterId,licenseClass,isCritical,hasMedia,page,size));
    }
    @GetMapping("/theory-banks/{bankVersion}/questions/{sourceQuestionId}")
    public ResponseEntity<Detail> detail(@PathVariable String bankVersion,@PathVariable int sourceQuestionId){
        return ok(service.detail(bankVersion,sourceQuestionId));
    }
    @PostMapping("/theory-banks/{bankVersion}/clone-draft")
    public ResponseEntity<Draft> clone(@PathVariable String bankVersion,@RequestBody CreateDraft request){
        return ok(service.cloneDraft(bankVersion,request));
    }
    @PatchMapping("/theory-bank-drafts/{draftId}/questions/{sourceQuestionId}")
    public ResponseEntity<Detail> patch(@PathVariable UUID draftId,@PathVariable int sourceQuestionId,
                                        @RequestBody EditQuestion request){
        return ok(service.patch(draftId,sourceQuestionId,request));
    }
    @GetMapping("/theory-bank-drafts/{draftId}/changes")
    public ResponseEntity<List<Change>> changes(@PathVariable UUID draftId){return ok(service.changes(draftId));}
    @PostMapping("/theory-bank-drafts/{draftId}/validate")
    public ResponseEntity<Validation> validate(@PathVariable UUID draftId,@RequestBody CheckRequest request){
        return ok(service.validate(draftId,request));
    }
}
