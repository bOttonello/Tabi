package com.tabi.auth;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
public class TabiUserDetailsService implements UserDetailsService {
    private final NamedParameterJdbcTemplate jdbc;

    public TabiUserDetailsService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        String normalized = username == null ? "" : username.trim().toLowerCase();
        return jdbc.query(
                        """
                        SELECT id, restaurant_id, username, display_name, password_hash, role, active
                        FROM app_users
                        WHERE username = :username
                        """,
                        new MapSqlParameterSource("username", normalized),
                        (rs, rowNum) -> new TabiPrincipal(
                                rs.getLong("id"),
                                rs.getLong("restaurant_id"),
                                rs.getString("username"),
                                rs.getString("display_name"),
                                rs.getString("password_hash"),
                                UserRole.valueOf(rs.getString("role")),
                                rs.getBoolean("active")
                        )
                ).stream()
                .findFirst()
                .orElseThrow(() -> new UsernameNotFoundException("Usuario no encontrado"));
    }
}
