package com.dts.content_builder.simulation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
@RestControllerAdvice(assignableTypes={SimulationBankController.class,InternalSimulationBankController.class,SimulationAdminReadController.class,SimulationAdminPresetController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SimulationBankAdvice {
    private static final Logger log = LoggerFactory.getLogger(SimulationBankAdvice.class);

    public record Failure(int status,String error,String message,String traceId) { }
    private ResponseEntity<Failure> fail(int status,String code,String message) {
        return ResponseEntity.status(status).header("Cache-Control","no-store").body(new Failure(status,code,message,MDC.get("traceId")));
    }
    @ExceptionHandler(SimulationBankException.class) ResponseEntity<Failure> domain(SimulationBankException e) { return fail(e.status(),e.code(),e.getMessage()); }
    @ExceptionHandler(SimulationPresetException.class) ResponseEntity<Failure> preset(SimulationPresetException e) { return fail(e.status(),e.code(),e.getMessage()); }
    @ExceptionHandler(AccessDeniedException.class) ResponseEntity<Failure> denied() { return fail(403,"AUTH-403","Access denied"); }
    @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class}) ResponseEntity<Failure> invalid() { return fail(400,"SIM-400","Invalid simulation bank request"); }
    @ExceptionHandler(Exception.class)
    ResponseEntity<Failure> unexpected(Exception exception) {
        log.error("Simulation bank operation failed, traceId={}", MDC.get("traceId"), exception);
        return fail(500, "SIM-500", "Simulation bank operation failed");
    }
}
