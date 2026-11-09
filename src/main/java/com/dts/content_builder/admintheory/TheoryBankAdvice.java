package com.dts.content_builder.admintheory;

import com.dts.content_builder.api.response.ErrorResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes=TheoryBankController.class)
public class TheoryBankAdvice {
    @ExceptionHandler(TheoryBankException.class)
    public ResponseEntity<ErrorResponse> onError(TheoryBankException e){
        return ResponseEntity.status(e.status).body(ErrorResponse.builder().status(e.status.value())
            .error(e.code).message(e.getMessage()).traceId(MDC.get("traceId")).build());
    }
}
