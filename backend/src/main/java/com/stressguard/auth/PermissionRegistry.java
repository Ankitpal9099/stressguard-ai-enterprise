package com.stressguard.auth;

import com.stressguard.shared.security.Role;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;

/**
 * Which permissions each role has, read once at start-up from the tables roles / role_permissions
 * (the single source of truth, filled by migration V3). The application refuses to start if the database
 * and the Java enum Role disagree.
 */
@Component
public class PermissionRegistry {

    private final Map<Role, Set<String>> permissions = new EnumMap<>(Role.class);

    public PermissionRegistry(JdbcClient jdbc) {
        Set<String> codes = new HashSet<>(jdbc.sql("SELECT code FROM roles").query(String.class).list());
        for (Role role : Role.values()) {
            if (!codes.contains(role.name())) {
                throw new IllegalStateException("Role " + role + " exists in Java but not in the database table roles");
            }
            permissions.put(role, Set.copyOf(jdbc.sql("SELECT permission_code FROM role_permissions WHERE role_code = :role")
                    .param("role", role.name()).query(String.class).list()));
        }
        for (String code : codes) {
            try {
                Role.valueOf(code);
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("Role " + code + " exists in the database but not in the Java enum Role", e);
            }
        }
    }

    public Set<String> permissionsOf(Role role) {
        return permissions.get(role);
    }

    /** The role itself (ROLE_x) and each of its permissions as authorities. */
    public List<GrantedAuthority> authoritiesOf(Role role) {
        return java.util.stream.Stream.concat(
                        java.util.stream.Stream.of("ROLE_" + role.name()),
                        permissions.get(role).stream().sorted())
                .<GrantedAuthority>map(SimpleGrantedAuthority::new).toList();
    }
}
