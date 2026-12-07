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
        seedPresentation();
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

    private void seedPresentation() {
        String[][] menus = {
                {"facility-operations", "设施运行与停用", "设施", "", "10"},
                {"facility-catalog", "消防设施档案", "设施", "", "20"},
                {"equipment", "器材台账", "器材", "", "30"},
                {"purchase-workbench", "采购与入库工作台", "采购", "", "35"},
                {"purchase-requests", "采购申请", "采购", "", "40"},
                {"approvals", "审批", "采购", "", "50"},
                {"purchase-orders", "采购单", "采购", "", "60"},
                {"inspection-workbench", "巡检与整改工作台", "巡检", "", "65"},
                {"todos", "待办", "巡检", "", "70"},
                {"mobile-inspection", "扫码巡检", "巡检", "", "80"},
                {"remediations", "巡检整改", "巡检", "", "90"},
                {"coverage", "点位配备", "分析", "", "100"},
                {"dashboard", "合规看板", "分析", "", "110"},
                {"trends", "合规趋势", "分析", "", "120"},
                {"equipment-setup", "台账导入与巡检设置", "系统", "", "130"},
                {"business-administration", "系统管理", "系统", "", "140"},
                {"scene-models", "三维模型资产", "系统", "", "150"},
        };
        for (String[] menu : menus) {
            jdbc.update("""
                    INSERT INTO system_menu(page_key,label,group_key,icon,sort_order)
                    VALUES (?,?,?,?,?) ON CONFLICT (page_key) DO NOTHING
                    """, menu[0], menu[1], menu[2], menu[3], Integer.parseInt(menu[4]));
        }
        jdbc.update("INSERT INTO system_dict_type(type_key,name) VALUES ('model_category','器材型号类别') ON CONFLICT DO NOTHING");
        jdbc.update("INSERT INTO system_dict_type(type_key,name) VALUES ('scene_type','场景类型') ON CONFLICT DO NOTHING");
        String[][] categories = {{"灭火器", "灭火器"}, {"消火栓", "消火栓"}, {"火灾探测", "火灾探测"},
                {"应急照明", "应急照明"}, {"防火门", "防火门"}, {"防烟面罩", "防烟面罩"}};
        for (int index = 0; index < categories.length; index++) {
            jdbc.update("""
                    INSERT INTO system_dict_item(type_key,item_key,label,sort_order)
                    VALUES ('model_category',?,?,?) ON CONFLICT (type_key,item_key) DO NOTHING
                    """, categories[index][0], categories[index][1], (index + 1) * 10);
        }
        jdbc.update("""
                INSERT INTO system_dict_item(type_key,item_key,label,sort_order)
                VALUES ('scene_type','campus','完整园区',10) ON CONFLICT (type_key,item_key) DO NOTHING
                """);
        jdbc.update("""
                INSERT INTO system_dict_item(type_key,item_key,label,sort_order)
                VALUES ('scene_type','building','单栋建筑',20) ON CONFLICT (type_key,item_key) DO NOTHING
                """);
        jdbc.update("""
                INSERT INTO system_dict_item(type_key,item_key,label,sort_order)
                VALUES ('scene_type','floor','楼层模型',30) ON CONFLICT (type_key,item_key) DO NOTHING
                """);
    }
}
