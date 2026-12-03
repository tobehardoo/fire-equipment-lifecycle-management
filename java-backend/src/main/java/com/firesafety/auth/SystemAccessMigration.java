package com.firesafety.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** One-time mapping of existing roles and building scopes into department assignments. */
@Service
public class SystemAccessMigration {
    private final JdbcTemplate jdbc;

    public SystemAccessMigration(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void initialize() {
        // Serialize concurrent application starts before checking whether grants already exist.
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(739163840)", Object.class);
        Map<String, String> roles = Map.of("admin", "平台管理员", "safety_officer", "安全员",
                "inspector", "巡检员", "purchaser", "采购员");
        Set<String> newRoles = new HashSet<>();
        roles.forEach((key, name) -> {
            if (jdbc.update("""
                    INSERT INTO system_role(role_key,name,platform) VALUES (?,?,?)
                    ON CONFLICT (role_key) DO NOTHING
                    """, key, name, key.equals("admin")) > 0) {
                newRoles.add(key);
            }
        });
        for (var permission : BusinessPermissionCatalog.DEFINITIONS) {
            boolean newPermission = jdbc.update("""
                    INSERT INTO system_permission(permission_key,label,platform) VALUES (?,?,?)
                    ON CONFLICT (permission_key) DO NOTHING
                    """, permission.key(), permission.label(), permission.platform()) > 0;
            jdbc.update("""
                    UPDATE system_permission SET label = ?, platform = ?
                    WHERE permission_key = ? AND (label <> ? OR platform <> ?)
                    """, permission.label(), permission.platform(), permission.key(),
                    permission.label(), permission.platform());
            if (newPermission || newRoles.contains("admin")) {
                grant("admin", permission.key());
            }
            for (String role : permission.roles()) {
                if (newPermission || newRoles.contains(role)) {
                    grant(role, permission.key());
                }
            }
        }
        migrateUsers();
    }

    private void grant(String role, String permission) {
        jdbc.update("""
                INSERT INTO system_role_permission(role_key,permission_key) VALUES (?,?) ON CONFLICT DO NOTHING
                """, role, permission);
    }

    private void migrateUsers() {
        jdbc.update("""
                INSERT INTO system_department(name, all_buildings, legacy_user_id)
                SELECT '迁移范围 · ' || u.username || ' · ' || u.id, NOT u.limit_to_buildings, u.id
                FROM app_user u JOIN system_role r ON r.role_key = u.role
                WHERE NOT u.system_access_migrated AND u.deleted = 0 AND NOT r.platform
                ON CONFLICT (legacy_user_id) DO NOTHING
                """);
        jdbc.update("""
                INSERT INTO system_department_building(department_id, building)
                SELECT d.id, s.building FROM system_department d
                JOIN app_user u ON u.id = d.legacy_user_id AND NOT u.system_access_migrated
                JOIN business_user_building_scope s ON s.user_id = u.id
                ON CONFLICT DO NOTHING
                """);
        jdbc.update("""
                INSERT INTO system_assignment(user_id, department_id, role_key)
                SELECT u.id, d.id, r.role_key FROM app_user u JOIN system_role r ON r.role_key = u.role
                LEFT JOIN system_department d ON d.legacy_user_id = u.id
                WHERE NOT u.system_access_migrated AND u.deleted = 0 AND (r.platform OR d.id IS NOT NULL)
                ON CONFLICT DO NOTHING
                """);
        jdbc.update("UPDATE app_user SET system_access_migrated = TRUE WHERE NOT system_access_migrated");
    }
}
