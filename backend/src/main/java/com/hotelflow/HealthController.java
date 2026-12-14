package com.hotelflow;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class HealthController {
    private final HealthMapper database;

    HealthController(HealthMapper database) {
        this.database = database;
    }

    @GetMapping("/api/health")
    ResponseEntity<Health> health() {
        try {
            if (database.schemaExists()) {
                return ResponseEntity.ok(new Health("UP"));
            }
        } catch (DataAccessException unavailable) {
            // Never expose connection details on the public endpoint.
        }
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new Health("DOWN"));
    }

    record Health(String status) {}
}
