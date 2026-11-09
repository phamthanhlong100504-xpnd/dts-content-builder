package com.dts.content_builder.adminworkflow;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes=ReviewBridgeController.class)
public class ReviewBridgeAdvice {
    @ExceptionHandler(ReviewBridgeException.class)
    public ResponseEntity<Map<String,String>> fail(ReviewBridgeException e){
        return ResponseEntity.status(e.status).body(Map.of("code",e.code,"message",e.getMessage()));
    }
}
