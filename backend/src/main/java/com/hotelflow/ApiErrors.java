package com.hotelflow;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestControllerAdvice
class ApiErrors {
    @ExceptionHandler(Problem.class)
    ResponseEntity<Map<String, String>> rejected(Problem error) {
        return ResponseEntity.status(error.status).body(Map.of("code", error.getMessage()));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Map<String, String>> conflict() {
        return ResponseEntity.status(409).body(Map.of("code", "DATA_CONFLICT"));
    }
}
