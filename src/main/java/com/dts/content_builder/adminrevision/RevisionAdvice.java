package com.dts.content_builder.adminrevision;

import com.dts.content_builder.api.response.ErrorResponse;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.core.annotation.Order;
import org.springframework.core.Ordered;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = RevisionController.class)
public class RevisionAdvice {
    @ExceptionHandler(RevisionException.class)
    ResponseEntity<ErrorResponse> fail(RevisionException ex) {
        return ResponseEntity.status(ex.status).body(ErrorResponse.builder().status(ex.status.value())
            .error(ex.code).message(ex.getMessage()).traceId(MDC.get("traceId")).build());
    }
}
