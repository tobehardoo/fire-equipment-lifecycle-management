package com.firesafety.auth;

import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
public class BusinessScopeDirectory {
    private final JdbcTemplate jdbc;

    public BusinessScopeDirectory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean requiresBusinessIdentity() {
        return true;
    }

    public BusinessAuthority authority(BusinessActor actor) {
        if (actor == null || actor.id() == null) {
            return BusinessAuthority.EMPTY;
        }
        return BusinessAuthority.fromGrants(jdbc.query("""
                SELECT p.permission_key, p.platform,
                       (r.role_key = 'admin' AND r.platform AND a.department_id IS NULL)
                           OR COALESCE(d.all_buildings, false) AS all_buildings,
                       l.id AS location_id
                FROM system_assignment a
                JOIN app_user u ON u.id = a.user_id AND u.status = 1 AND u.deleted = 0
                JOIN system_role r ON r.role_key = a.role_key AND r.enabled
                JOIN system_role_permission grant_row ON grant_row.role_key = r.role_key
                JOIN system_permission p ON p.permission_key = grant_row.permission_key
                LEFT JOIN system_department d ON d.id = a.department_id AND d.enabled
                LEFT JOIN system_department_building b ON b.department_id = d.id
                LEFT JOIN placement_location l ON l.building = b.building AND l.deleted = 0
                WHERE a.user_id = ? AND (
                    (r.role_key = 'admin' AND r.platform AND a.department_id IS NULL)
                    OR (r.platform AND p.platform AND a.department_id IS NULL)
                    OR (NOT r.platform AND NOT p.platform AND d.id IS NOT NULL))
                ORDER BY p.permission_key, l.id
                """, (row, number) -> new BusinessAuthority.Grant(row.getString("permission_key"),
                row.getBoolean("platform"), row.getBoolean("all_buildings"), row.getObject("location_id", Long.class)),
                actor.id()));
    }

    public Access access(BusinessActor actor) {
        if (actor == null || actor.id() == null) {
            return new Access(List.of(), List.of(), Map.of(), false, List.of());
        }
        BusinessAuthority authority = authority(actor);
        List<AssignedRole> assignedRoles = jdbc.query("""
                SELECT DISTINCT r.role_key, r.name,
                       r.role_key = 'admin' AND r.platform AND a.department_id IS NULL AS platform_administrator
                FROM system_assignment a
                JOIN app_user u ON u.id = a.user_id AND u.status = 1 AND u.deleted = 0
                JOIN system_role r ON r.role_key = a.role_key AND r.enabled
                LEFT JOIN system_department d ON d.id = a.department_id AND d.enabled
                WHERE a.user_id = ? AND ((r.platform AND a.department_id IS NULL)
                    OR (NOT r.platform AND d.id IS NOT NULL))
                ORDER BY r.role_key
                """, (row, number) -> new AssignedRole(new Role(row.getString(1), row.getString(2)),
                row.getBoolean("platform_administrator")), actor.id());
        return new Access(assignedRoles.stream().map(AssignedRole::role).toList(),
                authority.permissions(), authority.scopes(),
                assignedRoles.stream().anyMatch(AssignedRole::platformAdministrator),
                jdbc.query("""
                        SELECT page_key,label,group_key,icon,sort_order FROM system_menu
                        WHERE enabled ORDER BY sort_order,page_key
                        """, (row, index) -> new Menu(row.getString(1), row.getString(2), row.getString(3),
                        row.getString(4), row.getInt(5))));
    }

    public List<Assignee> assignees(String permission, Long locationId) {
        return jdbc.query("""
                SELECT DISTINCT u.id, COALESCE(NULLIF(u.real_name, ''),u.username) AS name, u.role
                FROM app_user u JOIN system_assignment a ON a.user_id = u.id
                JOIN system_role r ON r.role_key = a.role_key AND r.enabled
                JOIN system_role_permission grant_row ON grant_row.role_key = r.role_key
                JOIN system_permission p ON p.permission_key = grant_row.permission_key AND NOT p.platform
                LEFT JOIN system_department d ON d.id = a.department_id AND d.enabled
                WHERE u.deleted = 0 AND u.status = 1 AND p.permission_key = ? AND (
                    (r.role_key = 'admin' AND r.platform AND a.department_id IS NULL)
                    OR (NOT r.platform AND d.id IS NOT NULL AND (d.all_buildings OR EXISTS (
                        SELECT 1 FROM system_department_building b
                        JOIN placement_location l ON l.building = b.building AND l.deleted = 0
                        WHERE b.department_id = d.id AND l.id = ?))))
                ORDER BY name, u.id
                """, (row, index) -> new Assignee(row.getLong("id"), row.getString("name"),
                row.getString("role")), permission, locationId);
    }

    public Directory directory() {
        List<String> buildings = jdbc.queryForList("""
                SELECT DISTINCT building FROM placement_location
                WHERE deleted = 0 AND building IS NOT NULL AND btrim(building) <> '' ORDER BY building
                """, String.class);
        List<UserScope> users = jdbc.query("""
                SELECT u.id, u.username, u.real_name, u.role, u.limit_to_buildings,
                    ARRAY(SELECT s.building FROM business_user_building_scope s
                          WHERE s.user_id = u.id ORDER BY s.building) AS buildings
                FROM app_user u WHERE u.status = 1 AND u.deleted = 0 ORDER BY u.username
                """, (result, row) -> new UserScope(result.getLong("id"), result.getString("username"),
                result.getString("real_name"), result.getString("role"), result.getBoolean("limit_to_buildings"),
                List.of((String[]) result.getArray("buildings").getArray())));
        return new Directory(buildings, users, requiresBusinessIdentity());
    }

    @Transactional
    public void replace(long userId, boolean restricted, List<String> buildings) {
        List<String> requested = buildings == null ? List.of() : buildings.stream().distinct().toList();
        if ((restricted && requested.isEmpty()) || (!restricted && !requested.isEmpty())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择至少一个楼栋，或使用全机构数据范围");
        }
        if (requested.size() > 200 || requested.stream().anyMatch(value -> value == null || value.isBlank()
                || !Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM placement_location WHERE building = ? AND deleted = 0)
                    """, Boolean.class, value)))) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "楼栋必须来自现有点位");
        }
        int changed = jdbc.update("""
                UPDATE app_user SET limit_to_buildings = ?, update_time = CURRENT_TIMESTAMP
                WHERE id = ? AND status = 1 AND deleted = 0 AND role <> 'admin'
                """, restricted, userId);
        if (changed != 1) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择启用的非管理员业务人员");
        }
        List<Long> departments = jdbc.queryForList("""
                SELECT d.id FROM system_department d
                JOIN system_assignment a ON a.department_id = d.id AND a.user_id = ?
                WHERE d.legacy_user_id = ?
                """, Long.class, userId, userId);
        if (departments.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "此账号的权限由部门任职管理");
        }
        long departmentId = departments.get(0);
        jdbc.update("UPDATE system_department SET all_buildings = ? WHERE id = ?", !restricted, departmentId);
        jdbc.update("DELETE FROM system_department_building WHERE department_id = ?", departmentId);
        jdbc.update("DELETE FROM business_user_building_scope WHERE user_id = ?", userId);
        for (String building : requested) {
            jdbc.update("INSERT INTO business_user_building_scope (user_id, building) VALUES (?, ?)", userId, building);
            jdbc.update("INSERT INTO system_department_building (department_id, building) VALUES (?, ?)", departmentId, building);
        }
    }

    public record Role(String key, String name) {
    }

    public record Assignee(long id, String name, String role) {
    }

    private record AssignedRole(Role role, boolean platformAdministrator) {
    }

    public record Menu(String key, String label, String group, String icon, int order) {
    }

    public record Access(List<Role> roles, List<String> permissions, Map<String, BusinessDataScope> scopes,
                         boolean platformAdmin, List<Menu> menus) {
    }

    public record UserScope(long id, String username, String realName, String role, boolean restricted,
                            List<String> buildings) {
    }

    public record Directory(List<String> buildings, List<UserScope> users, boolean businessIdentityRequired) {
    }
}
