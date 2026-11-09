package com.dts.content_builder.adminworkflow;

import static com.dts.content_builder.adminworkflow.ReviewBridgeModel.*;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/content-builder/admin/workflows")
public class ReviewBridgeController {
    private final ReviewBridgeService service;
    public ReviewBridgeController(ReviewBridgeService service){this.service=service;}
    private <T> ResponseEntity<T> ok(T value){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
    @PostMapping("/{kind}/{draftId}/submit-review")
    public ResponseEntity<ReviewStatus> submit(@PathVariable String kind,@PathVariable UUID draftId,@RequestBody Submit request){
        return ok(service.submit(kind,draftId,request));
    }
    @GetMapping("/{kind}/{draftId}/review-status")
    public ResponseEntity<ReviewStatus> status(@PathVariable String kind,@PathVariable UUID draftId){
        return ok(service.status(kind,draftId));
    }
}
