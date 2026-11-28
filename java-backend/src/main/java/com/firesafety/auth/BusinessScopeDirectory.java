package com.firesafety.auth;

import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class BusinessScopeDirectory {
    private final JdbcTemplate jdbc;

    public BusinessScopeDirectory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean requiresBusinessIdentity() {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM app_user WHERE deleted = 0 AND limit_to_buildings)
                """, Boolean.class));
    }

    public BusinessDataScope forActor(BusinessActor actor) {
        if (actor.id() == null || "admin".equals(actor.role())) {
            return BusinessDataScope.UNRESTRICTED;
        }
        return jdbc.query("""
                SELECT u.limit_to_buildings, l.id AS location_id
                FROM app_user u
                LEFT JOIN business_user_building_scope s ON s.user_id = u.id
                LEFT JOIN placement_location l ON l.building = s.building AND l.deleted = 0
                WHERE u.id = ? AND u.status = 1 AND u.deleted = 0
                """, result -> {
            if (!result.next()) {
                return new BusinessDataScope(true, List.of());
            }
            if (!result.getBoolean("limit_to_buildings")) {
                return BusinessDataScope.UNRESTRICTED;
            }
            var locations = new java.util.ArrayList<Long>();
            do {
                Long id = result.getObject("location_id", Long.class);
                if (id != null) {
                    locations.add(id);
                }
            } while (result.next());
            return new BusinessDataScope(true, locations);
        }, actor.id());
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
        jdbc.update("DELETE FROM business_user_building_scope WHERE user_id = ?", userId);
        for (String building : requested) {
            jdbc.update("INSERT INTO business_user_building_scope (user_id, building) VALUES (?, ?)", userId, building);
        }
    }

    public record UserScope(long id, String username, String realName, String role, boolean restricted,
                            List<String> buildings) {
    }

    public record Directory(List<String> buildings, List<UserScope> users, boolean businessIdentityRequired) {
    }
}
