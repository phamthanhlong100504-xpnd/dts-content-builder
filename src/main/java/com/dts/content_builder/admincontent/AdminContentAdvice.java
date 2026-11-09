package com.dts.content_builder.admincontent;

import com.dts.content_builder.api.response.ErrorResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes=AdminContentController.class)
public class AdminContentAdvice {
    @ExceptionHandler(AdminContentException.class)
    public ResponseEntity<ErrorResponse> fail(AdminContentException e){return ResponseEntity.status(e.status)
      .body(ErrorResponse.builder().status(e.status.value()).error(e.code).message(e.getMessage()).traceId(MDC.get("traceId")).build());}
}
