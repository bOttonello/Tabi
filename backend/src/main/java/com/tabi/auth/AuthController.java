package com.tabi.auth;

import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class AuthController {
    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        return Map.of("headerName", token.getHeaderName(), "token", token.getToken());
    }

    @GetMapping("/session")
    public Map<String, String> session(Authentication authentication) {
        TabiPrincipal principal = (TabiPrincipal) authentication.getPrincipal();
        return Map.of(
                "role", principal.role().name(),
                "displayName", principal.displayName()
        );
    }
}
