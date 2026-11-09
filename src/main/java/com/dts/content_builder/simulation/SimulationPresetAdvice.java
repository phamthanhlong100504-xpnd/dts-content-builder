package com.dts.content_builder.simulation;

import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes={SimulationPresetController.class,InternalSimulationPresetController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SimulationPresetAdvice {
    public record Failure(int status,String error,String message,String traceId) { }
    private ResponseEntity<Failure> fail(int status,String code,String message){return ResponseEntity.status(status).header("Cache-Control","no-store").body(new Failure(status,code,message,MDC.get("traceId")));}
    @ExceptionHandler(SimulationPresetException.class)ResponseEntity<Failure> domain(SimulationPresetException e){return fail(e.status(),e.code(),e.getMessage());}
    @ExceptionHandler(SimulationBankException.class)ResponseEntity<Failure> media(SimulationBankException e){return fail(e.status(),"SIM-PRESET-"+e.status(),"Preset resources could not be verified");}
    @ExceptionHandler(AccessDeniedException.class)ResponseEntity<Failure> denied(){return fail(403,"AUTH-403","Access denied");}
    @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class})ResponseEntity<Failure> invalid(){return fail(400,"SIM-PRESET-400","Invalid preset request");}
    @ExceptionHandler(DataAccessException.class)ResponseEntity<Failure> database(){return fail(503,"SIM-PRESET-503","Preset storage is unavailable; reconcile before retrying writes");}
    @ExceptionHandler(Exception.class)ResponseEntity<Failure> unexpected(){return fail(500,"SIM-PRESET-500","Preset operation failed");}
}
