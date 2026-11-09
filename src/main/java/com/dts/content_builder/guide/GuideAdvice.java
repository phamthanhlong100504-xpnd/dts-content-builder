package com.dts.content_builder.guide;

import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes=GuideController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GuideAdvice {
    public record Failure(int status,String error,String message,String traceId) { }
    private ResponseEntity<Failure> fail(int status,String code,String message) { return ResponseEntity.status(status).header("Cache-Control","no-store").body(new Failure(status,code,message,MDC.get("traceId"))); }
    @ExceptionHandler(GuideException.class) ResponseEntity<Failure> domain(GuideException e) { return fail(e.status(),e.code(),e.getMessage()); }
    @ExceptionHandler(AccessDeniedException.class) ResponseEntity<Failure> denied() { return fail(403,"GUIDE-403","Access denied"); }
    @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class,MissingServletRequestParameterException.class}) ResponseEntity<Failure> invalid() { return fail(400,"GUIDE-400","Invalid guide request"); }
    @ExceptionHandler(org.springframework.dao.DataAccessException.class) ResponseEntity<Failure> database() { return fail(503,"GUIDE-503","Guide storage is unavailable; reload before retrying a write"); }
    @ExceptionHandler(Exception.class) ResponseEntity<Failure> unexpected() { return fail(500,"GUIDE-500","Guide operation failed"); }
}
