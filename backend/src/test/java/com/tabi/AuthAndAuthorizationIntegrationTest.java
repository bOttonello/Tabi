package com.tabi;

import com.tabi.auth.TabiPrincipal;
import com.tabi.auth.UserRole;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
class AuthAndAuthorizationIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void loginCreatesServerSessionAndUsesHashedPassword() throws Exception {
        mockMvc.perform(post("/api/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", "gerente")
                        .param("password", "1234"))
                .andExpect(status().isOk())
                .andExpect(cookie().exists("TABI_SESSION"))
                .andExpect(jsonPath("$.role").value("MANAGER"));

        String hash = jdbc.queryForObject(
                "SELECT password_hash FROM app_users WHERE username = 'gerente'",
                String.class
        );
        Integer sessions = jdbc.queryForObject("SELECT COUNT(*) FROM SPRING_SESSION", Integer.class);

        assertThat(hash).isNotEqualTo("1234");
        assertThat(passwordEncoder.matches("1234", hash)).isTrue();
        assertThat(sessions).isGreaterThan(0);
    }

    @Test
    void protectedEndpointsRejectAnonymousRequests() throws Exception {
        mockMvc.perform(get("/api/menu"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void managerCanCreateCategoriesAndWaiterCannot() throws Exception {
        TabiPrincipal manager = principal("gerente", UserRole.MANAGER);
        TabiPrincipal waiter = principal("mesero", UserRole.WAITER);

        mockMvc.perform(post("/api/categories")
                        .with(user(manager))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Pastas de prueba\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.categories[0].name").value("Pastas de prueba"));

        mockMvc.perform(post("/api/categories")
                        .with(user(waiter))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"No autorizada\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void authenticatedWritesRequireCsrfToken() throws Exception {
        TabiPrincipal manager = principal("gerente", UserRole.MANAGER);

        mockMvc.perform(post("/api/categories")
                        .with(user(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Sin token\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void waiterAndCookActionsAreSeparatedByRole() throws Exception {
        TabiPrincipal waiter = principal("mesero", UserRole.WAITER);
        TabiPrincipal cook = principal("cocinero", UserRole.COOK);

        mockMvc.perform(post("/api/orders/items/999/start")
                        .with(user(waiter))
                        .with(csrf()))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/orders/999")
                        .with(user(cook))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/orders/999")
                        .with(user(cook))
                        .with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void deliveryPriorityAndMetricsEnforcePermissionsAndValidation() throws Exception {
        TabiPrincipal waiter = principal("mesero", UserRole.WAITER);
        TabiPrincipal cook = principal("cocinero", UserRole.COOK);
        TabiPrincipal manager = principal("gerente", UserRole.MANAGER);
        mockMvc.perform(get("/api/metrics").with(user(manager)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.serviceDate").exists());
        mockMvc.perform(get("/api/metrics").with(user(waiter))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/metrics").with(user(cook))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/metrics")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/orders/999/confirm").with(user(cook)).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/orders/999/confirm").with(user(manager)).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/orders/999/confirm").with(user(waiter)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/orders/999/confirm").with(user(waiter)).with(csrf()))
                .andExpect(status().isNotFound());
        for (TabiPrincipal actor : new TabiPrincipal[]{waiter, cook, manager}) {
            mockMvc.perform(patch("/api/orders/999/priority").with(user(actor)).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"priority\":\"URGENT\"}"))
                    .andExpect(status().isNotFound());
        }
        mockMvc.perform(patch("/api/orders/999/priority").with(user(waiter))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"priority\":\"URGENT\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/orders/999/priority").with(user(cook)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch("/api/orders/999/priority").with(user(cook)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"priority\":\"INVALID\"}"))
                .andExpect(status().isBadRequest());
    }

    private TabiPrincipal principal(String username, UserRole role) {
        return jdbc.queryForObject(
                """
                SELECT id, restaurant_id, username, display_name, password_hash, active
                FROM app_users WHERE username = ?
                """,
                (rs, rowNum) -> new TabiPrincipal(
                        rs.getLong("id"),
                        rs.getLong("restaurant_id"),
                        rs.getString("username"),
                        rs.getString("display_name"),
                        rs.getString("password_hash"),
                        role,
                        rs.getBoolean("active")
                ),
                username
        );
    }
}
