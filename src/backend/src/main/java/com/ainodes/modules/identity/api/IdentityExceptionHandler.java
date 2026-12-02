package com.ainodes.modules.identity.api;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;

@RestControllerAdvice(basePackages = "com.ainodes.modules.identity.api")
public class IdentityExceptionHandler {
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<?> forbidden(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode()).body(Map.of("error", exception.getReason() == null ? "请求失败" : exception.getReason()));
    }
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<?> conflict(DataIntegrityViolationException exception) {
        return ResponseEntity.status(409).body(Map.of("error", "账户或成员关系已存在，请刷新后重试"));
    }
}
