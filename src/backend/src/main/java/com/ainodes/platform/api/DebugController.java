package com.ainodes.platform.api;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.Map;

@RestController
@RequestMapping("/api/debug")
public class DebugController {

    private static final String BUILD_MARKER = "workspace-fallback-2026-06-03-1748";

    @GetMapping("/version")
    public ResponseEntity<?> version() {
        return ResponseEntity.ok(Map.of(
            "marker", BUILD_MARKER,
            "serverTime", LocalDateTime.now().toString()
        ));
    }
}
