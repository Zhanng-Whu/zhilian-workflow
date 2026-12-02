package com.ainodes.platform.web;

import com.ainodes.modules.identity.domain.Account;
import com.ainodes.modules.identity.application.AuthService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Map;
import java.util.Optional;

@Component
public class AuthInterceptor implements HandlerInterceptor {

    @Autowired private AuthService authService;

    @Value("${auth.enabled:true}")
    private boolean authEnabled;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (!authEnabled || "OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }

        Optional<Account> account = authService.authenticate(request);
        if (account.isPresent()) {
            request.setAttribute("currentAccount", account.get());
            return true;
        }

        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(Map.of("error", "未登录或会话已过期")));
        return false;
    }
}
