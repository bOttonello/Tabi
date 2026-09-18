package com.tabi.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tabi.auth.TabiPrincipal;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;

import java.io.IOException;
import java.util.Map;

@Configuration
public class SecurityConfig {
    private final ObjectMapper objectMapper;

    public SecurityConfig(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        CookieCsrfTokenRepository csrfRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfRepository.setCookiePath("/");

        CsrfTokenRequestAttributeHandler csrfHandler = new CsrfTokenRequestAttributeHandler();
        csrfHandler.setCsrfRequestAttributeName("_csrf");

        http
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfRepository)
                        .csrfTokenRequestHandler(csrfHandler)
                )
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/", "/index.html", "/app.js", "/styles.css", "/favicon.ico").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/login").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/categories", "/api/products").hasRole("MANAGER")
                        .requestMatchers(HttpMethod.PATCH, "/api/products/*/availability").hasRole("MANAGER")
                        .requestMatchers(HttpMethod.POST, "/api/orders").hasRole("WAITER")
                        .requestMatchers(HttpMethod.GET, "/api/metrics").hasRole("MANAGER")
                        .requestMatchers(HttpMethod.PATCH, "/api/orders/*/priority").hasAnyRole("WAITER", "COOK", "MANAGER")
                        .requestMatchers(HttpMethod.POST, "/api/orders/*/confirm").hasRole("WAITER")
                        .requestMatchers(HttpMethod.PATCH, "/api/orders/*").hasRole("WAITER")
                        .requestMatchers(HttpMethod.DELETE, "/api/orders/*").hasRole("WAITER")
                        .requestMatchers(HttpMethod.POST, "/api/orders/items/*/start", "/api/orders/items/*/complete").hasRole("COOK")
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().permitAll()
                )
                .formLogin(form -> form
                        .loginProcessingUrl("/api/login")
                        .successHandler((request, response, authentication) -> {
                            TabiPrincipal principal = (TabiPrincipal) authentication.getPrincipal();
                            writeJson(response, HttpServletResponse.SC_OK, Map.of(
                                    "role", principal.role().name(),
                                    "displayName", principal.displayName()
                            ));
                        })
                        .failureHandler((request, response, exception) ->
                                writeJson(response, HttpServletResponse.SC_UNAUTHORIZED,
                                        Map.of("error", "Usuario o contrasena incorrectos")))
                )
                .logout(logout -> logout
                        .logoutUrl("/api/logout")
                        .deleteCookies("TABI_SESSION")
                        .logoutSuccessHandler((request, response, authentication) ->
                                writeJson(response, HttpServletResponse.SC_OK, Map.of("loggedOut", true)))
                )
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) ->
                                writeJson(response, HttpServletResponse.SC_UNAUTHORIZED,
                                        Map.of("error", "Inicia sesion para continuar")))
                        .accessDeniedHandler((request, response, exception) ->
                                writeJson(response, HttpServletResponse.SC_FORBIDDEN,
                                        Map.of("error", "Tu rol no tiene permiso para esta accion")))
                );

        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    private void writeJson(HttpServletResponse response, int status, Object payload) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getOutputStream(), payload);
    }
}
