package com.dts.content_builder.adminrelease;

import com.dts.content_builder.api.response.ErrorResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes=ReleaseController.class)
public class ReleaseAdvice {
    @ExceptionHandler(ReleaseException.class)
    ResponseEntity<ErrorResponse> error(ReleaseException exception) {
        return ResponseEntity.status(exception.status).body(ErrorResponse.builder()
            .status(exception.status.value()).error(exception.code)
            .message(exception.getMessage()).traceId(MDC.get("traceId")).build());
    }
}
