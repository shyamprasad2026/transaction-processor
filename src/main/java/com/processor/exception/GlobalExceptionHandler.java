package com.processor.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> handleSystemFailures(Exception ex) {
        log.error("[MONITORING_ALERT] Unexpected processing failure intercepted", ex);
        return ResponseEntity.internalServerError().body(Map.of("error", "Safe error handling triggered. Core state remains intact."));
    }
}
