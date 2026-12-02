package com.ainodes.modules.canvas.api;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import java.util.Map;

/** Row-lock ordering can race an AI write. Abort the transaction and require an explicit fresh edit. */
@RestControllerAdvice(basePackages={"com.ainodes.modules.canvas.api", "com.ainodes.modules.topology.api"})
@Order(Ordered.HIGHEST_PRECEDENCE)
public class BoardConcurrencyAdvice {
    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    public ResponseEntity<Map<String,String>> status(org.springframework.web.server.ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("error",error.getReason()==null?"请求失败":error.getReason()));
    }
    @ExceptionHandler({ConcurrencyFailureException.class, jakarta.persistence.PessimisticLockException.class, jakarta.persistence.OptimisticLockException.class, org.hibernate.exception.LockAcquisitionException.class})
    public ResponseEntity<Map<String,String>> conflict(RuntimeException error) {
        return ResponseEntity.status(409).body(Map.of("error","组织面板发生并发修改，本次操作已取消。请重新加载后再操作。"));
    }
}
