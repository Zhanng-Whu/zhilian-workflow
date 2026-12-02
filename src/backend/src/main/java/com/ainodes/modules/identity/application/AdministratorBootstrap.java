package com.ainodes.modules.identity.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Operator opt-in only. Disable the bootstrap flag and remove the secret after provisioning. */
@Component
public class AdministratorBootstrap implements ApplicationRunner {
    private final AuthService auth;
    @Value("${auth.bootstrap.enabled:${AUTH_BOOTSTRAP_ENABLED:false}}") private boolean enabled;
    @Value("${auth.bootstrap.username:${AUTH_BOOTSTRAP_USERNAME:}}") private String username;
    @Value("${auth.bootstrap.password:${AUTH_BOOTSTRAP_PASSWORD:}}") private String password;
    @Value("${auth.bootstrap.name:${AUTH_BOOTSTRAP_NAME:平台管理员}}") private String name;
    public AdministratorBootstrap(AuthService auth) { this.auth = auth; }
    @Override public void run(ApplicationArguments args) {
        if (enabled) {
            if (username.isBlank() || password.isBlank()) throw new IllegalStateException("管理员初始化必须显式提供用户名与密码");
            auth.bootstrapAdministrator(username, password, name);
        }
    }
}
