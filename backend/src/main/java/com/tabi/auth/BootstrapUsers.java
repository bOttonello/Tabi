package com.tabi.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Component
public class BootstrapUsers implements ApplicationRunner {
    private final NamedParameterJdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final String bootstrapPassword;

    public BootstrapUsers(
            NamedParameterJdbcTemplate jdbc,
            PasswordEncoder passwordEncoder,
            @Value("${tabi.bootstrap-password}") String bootstrapPassword
    ) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.bootstrapPassword = bootstrapPassword;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        Long restaurantId = jdbc.queryForObject(
                "SELECT id FROM restaurants WHERE slug = :slug",
                new MapSqlParameterSource("slug", "tabi-demo"),
                Long.class
        );

        List<SeedUser> users = List.of(
                new SeedUser("gerente", "Gerente", UserRole.MANAGER),
                new SeedUser("mesero", "Mesero", UserRole.WAITER),
                new SeedUser("cocinero", "Cocinero", UserRole.COOK)
        );

        for (SeedUser user : users) {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM app_users WHERE restaurant_id = :restaurantId AND username = :username",
                    new MapSqlParameterSource()
                            .addValue("restaurantId", restaurantId)
                            .addValue("username", user.username()),
                    Integer.class
            );
            if (count != null && count == 0) {
                jdbc.update(
                        """
                        INSERT INTO app_users (restaurant_id, username, display_name, password_hash, role)
                        VALUES (:restaurantId, :username, :displayName, :passwordHash, :role)
                        """,
                        new MapSqlParameterSource()
                                .addValue("restaurantId", restaurantId)
                                .addValue("username", user.username())
                                .addValue("displayName", user.displayName())
                                .addValue("passwordHash", passwordEncoder.encode(bootstrapPassword))
                                .addValue("role", user.role().name())
                );
            }
        }
    }

    private record SeedUser(String username, String displayName, UserRole role) {
    }
}
