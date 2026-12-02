package com.ainodes.platform.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Map;

@Component
public class RedisRateLimitInterceptor implements HandlerInterceptor {
    private final RequestRateLimiter limiter;
    private final ObjectMapper objectMapper;
    @org.springframework.beans.factory.annotation.Autowired private TrustedClientAddress trustedClientAddress;
    @Value("${rate-limit.enabled:true}") private boolean enabled;
    @Value("${rate-limit.requests-per-minute:300}") private int requestsPerMinute;

    public RedisRateLimitInterceptor(RequestRateLimiter limiter, ObjectMapper objectMapper) {
        this.limiter = limiter;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (!enabled || "OPTIONS".equalsIgnoreCase(request.getMethod())) return true;
        String identity = clientAddress(request);
        Object pattern = request.getAttribute(org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String route = pattern == null ? request.getRequestURI().replaceAll("/[0-9a-fA-F-]{16,}", "/:id") : pattern.toString();
        // Fixed-size keys bound memory even with attacker-controlled paths. MVC
        // route patterns put different resource IDs into the same quota bucket.
        String identityRoute = identity + "\n" + request.getMethod() + "\n" + route;
        String key = "cowoker:rate:v2:" + java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
            .digest(identityRoute.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var decision = limiter.check(key, requestsPerMinute);
        if (decision == RequestRateLimiter.Decision.ALLOW) return true;
        boolean limited = decision == RequestRateLimiter.Decision.LIMITED;
        response.setStatus(limited ? 429 : 503);
        response.setHeader("Retry-After", limited ? "60" : "5");
        response.setHeader("Cache-Control", "no-store");
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(Map.of("error", limited ? "请求过于频繁，请稍后再试" : "请求较多，请稍后重试")));
        return false;
    }

    private String clientAddress(HttpServletRequest request) {
        return trustedClientAddress.resolve(request);
    }
}
