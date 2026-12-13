package com.firesafety.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.auth.BusinessActor;
import com.firesafety.auth.BusinessPermissionCatalog;
import com.firesafety.common.enums.EquipmentCategoryEnum;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.PageResult;
import com.firesafety.common.exception.BusinessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Platform-admin writes to the same assignments that authorize business requests. */
@Service
public class SystemManagementService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public SystemManagementService(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public Overview overview() {
        Map<String, List<String>> rolePermissions = new HashMap<>();
        jdbc.query("SELECT role_key,permission_key FROM system_role_permission ORDER BY permission_key", row -> {
            rolePermissions.computeIfAbsent(row.getString(1), unused -> new ArrayList<>()).add(row.getString(2));
        });
        List<Role> roles = jdbc.query("SELECT role_key,name,enabled,platform FROM system_role ORDER BY platform DESC,name",
                (row, index) -> new Role(row.getString(1), row.getString(2), row.getBoolean(3), row.getBoolean(4),
                        rolePermissions.getOrDefault(row.getString(1), List.of())));
        Map<Long, List<String>> departmentBuildings = new HashMap<>();
        jdbc.query("SELECT department_id,building FROM system_department_building ORDER BY building", row -> {
            departmentBuildings.computeIfAbsent(row.getLong(1), unused -> new ArrayList<>()).add(row.getString(2));
        });
        List<Department> departments = jdbc.query("""
                SELECT id,name,enabled,all_buildings,legacy_user_id FROM system_department ORDER BY name,id
                """, (row, index) -> new Department(row.getLong(1), row.getString(2), row.getBoolean(3),
                row.getBoolean(4), departmentBuildings.getOrDefault(row.getLong(1), List.of()),
                row.getObject(5, Long.class)));
        Map<Long, List<Assignment>> userAssignments = new HashMap<>();
        jdbc.query("SELECT id,user_id,department_id,role_key FROM system_assignment ORDER BY id", row -> {
            userAssignments.computeIfAbsent(row.getLong(2), unused -> new ArrayList<>()).add(
                    new Assignment(row.getLong(1), row.getObject(3, Long.class), row.getString(4)));
        });
        List<User> users = jdbc.query("""
                SELECT id,username,real_name,status,role FROM app_user WHERE deleted = 0 ORDER BY username
                """, (row, index) -> new User(row.getLong(1), row.getString(2), row.getString(3),
                row.getInt(4) == 1, row.getString(5), userAssignments.getOrDefault(row.getLong(1), List.of())));
        List<Permission> permissions = jdbc.query("""
                SELECT permission_key,label,platform FROM system_permission ORDER BY platform DESC,permission_key
                """, (row, index) -> new Permission(row.getString(1), row.getString(2), row.getBoolean(3)));
        List<String> buildings = jdbc.queryForList("""
                SELECT name FROM (
                  SELECT name FROM site_building WHERE deleted = 0 AND enabled = true
                  UNION
                  SELECT DISTINCT building AS name FROM placement_location
                  WHERE deleted = 0 AND building IS NOT NULL AND btrim(building) <> ''
                ) b ORDER BY name
                """, String.class);
        List<Menu> menus = jdbc.query("""
                SELECT page_key,label,group_key,icon,sort_order,enabled FROM system_menu ORDER BY sort_order,page_key
                """, (row, index) -> new Menu(row.getString(1), row.getString(2), row.getString(3),
                row.getString(4), row.getInt(5), row.getBoolean(6)));
        List<DictionaryType> types = jdbc.query("""
                SELECT type_key,name,enabled FROM system_dict_type ORDER BY type_key
                """, (row, index) -> new DictionaryType(row.getString(1), row.getString(2), row.getBoolean(3)));
        List<DictionaryItem> items = jdbc.query("""
                SELECT id,type_key,item_key,label,sort_order,enabled FROM system_dict_item ORDER BY type_key,sort_order,id
                """, (row, index) -> new DictionaryItem(row.getLong(1), row.getString(2), row.getString(3),
                row.getString(4), row.getInt(5), row.getBoolean(6)));
        return new Overview(roles, departments, users, permissions, buildings, menus, types, items);
    }

    @Transactional
    public void createRole(RoleDraft draft) {
        String key = key(draft.key(), 60, "角色编码");
        if (Set.of("admin", "safety_officer", "inspector", "purchaser").contains(key)) {
            throw invalid("内置角色已存在，请编辑原角色");
        }
        List<String> permissions = businessPermissions(draft.permissions());
        try {
            jdbc.update("INSERT INTO system_role(role_key,name,platform,enabled) VALUES (?,?,false,?)",
                    key, name(draft.name(), 100, "角色名称"), draft.enabled());
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(ResultCode.DATA_EXISTS, "角色编码已存在");
        }
        replaceRolePermissions(key, permissions);
        audit("create", "role", key, null, role(key));
    }

    @Transactional
    public void updateRole(String roleKey, RoleEdit draft) {
        if ("admin".equals(roleKey)) throw invalid("平台管理员角色不可修改");
        jdbc.queryForList("SELECT role_key FROM system_role WHERE role_key=? FOR UPDATE", String.class, roleKey);
        Role before = role(roleKey);
        if (before == null || before.platform()) throw invalid("只能编辑已有业务角色");
        List<String> permissions = businessPermissions(draft.permissions());
        jdbc.update("UPDATE system_role SET name=?,enabled=? WHERE role_key=?",
                name(draft.name(), 100, "角色名称"), draft.enabled(), roleKey);
        jdbc.update("DELETE FROM system_role_permission WHERE role_key=?", roleKey);
        replaceRolePermissions(roleKey, permissions);
        audit("update", "role", roleKey, before, role(roleKey));
    }

    @Transactional
    public long createDepartment(DepartmentDraft draft) {
        List<String> buildings = validBuildings(draft.allBuildings(), draft.buildings());
        long id;
        try {
            id = jdbc.queryForObject("""
                    INSERT INTO system_department(name,enabled,all_buildings) VALUES (?,?,?) RETURNING id
                    """, Long.class, name(draft.name(), 100, "部门名称"), draft.enabled(), draft.allBuildings());
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(ResultCode.DATA_EXISTS, "部门名称已存在");
        }
        replaceBuildings(id, buildings);
        audit("create", "department", Long.toString(id), null, department(id));
        return id;
    }

    @Transactional
    public void updateDepartment(long id, DepartmentDraft draft) {
        jdbc.queryForList("SELECT id FROM system_department WHERE id=? FOR UPDATE", Long.class, id);
        Department before = department(id);
        if (before == null) throw invalid("部门不存在");
        List<String> buildings = validBuildings(draft.allBuildings(), draft.buildings());
        try {
            jdbc.update("UPDATE system_department SET name=?,enabled=?,all_buildings=? WHERE id=?",
                    name(draft.name(), 100, "部门名称"), draft.enabled(), draft.allBuildings(), id);
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(ResultCode.DATA_EXISTS, "部门名称已存在");
        }
        replaceBuildings(id, buildings);
        audit("update", "department", Long.toString(id), before, department(id));
    }

    @Transactional
    public long createUser(UserDraft draft) {
        String username = key(draft.username(), 50, "业务人员用户名");
        long id;
        try {
            id = jdbc.queryForObject("""
                    INSERT INTO app_user(username,password,real_name,role,status,system_access_migrated)
                    VALUES (?,'AUTH_SERVICE_ONLY',?,'inspector',2,true) RETURNING id
                    """, Long.class, username, name(draft.realName(), 50, "姓名"));
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(ResultCode.DATA_EXISTS, "业务人员用户名已存在");
        }
        audit("create", "user", Long.toString(id), null, user(id));
        return id;
    }

    @Transactional
    public void updateUser(long id, UserEdit draft) {
        User before = user(id);
        if (before == null) throw invalid("业务人员不存在");
        if (Long.valueOf(id).equals(BusinessActor.currentId()) && !draft.enabled()) throw invalid("不能停用当前管理员账号");
        jdbc.update("UPDATE app_user SET real_name=?,status=?,update_time=CURRENT_TIMESTAMP WHERE id=?",
                name(draft.realName(), 50, "姓名"), draft.enabled() ? 1 : 2, id);
        audit("update", "user", Long.toString(id), before, user(id));
    }

    @Transactional
    public void replaceAssignments(long userId, List<AssignmentDraft> drafts) {
        jdbc.queryForList("SELECT id FROM app_user WHERE id=? AND deleted=0 FOR UPDATE", Long.class, userId);
        User before = user(userId);
        if (before == null) throw invalid("业务人员不存在");
        if (drafts == null || drafts.size() > 100) throw invalid("任职数量无效");
        Set<String> identities = new HashSet<>();
        for (AssignmentDraft draft : drafts) {
            Role role = role(draft.roleKey());
            if (role == null || !role.enabled()) throw invalid("角色不存在或已停用");
            if (role.platform()) {
                if (!"admin".equals(role.key()) || draft.departmentId() != null) {
                    throw invalid("平台管理员任职必须直属平台");
                }
            } else {
                Department department = draft.departmentId() == null ? null : department(draft.departmentId());
                if (department == null || !department.enabled()) throw invalid("业务角色需要已启用的部门");
            }
            if (!identities.add(draft.roleKey() + ":" + draft.departmentId())) throw invalid("任职不可重复");
        }
        if (Long.valueOf(userId).equals(BusinessActor.currentId()) && before.assignments().stream()
                .anyMatch(entry -> "admin".equals(entry.roleKey()))
                && drafts.stream().noneMatch(entry -> "admin".equals(entry.roleKey()))) {
            throw invalid("不能撤销当前管理员的管理任职");
        }
        jdbc.update("DELETE FROM system_assignment WHERE user_id=?", userId);
        for (AssignmentDraft draft : drafts) {
            jdbc.update("INSERT INTO system_assignment(user_id,department_id,role_key) VALUES (?,?,?)",
                    userId, draft.departmentId(), draft.roleKey());
        }
        audit("replace", "assignment", Long.toString(userId), before.assignments(), user(userId).assignments());
    }

    public List<GrantSource> grantSources(long userId) {
        Overview overview = overview();
        User user = overview.users().stream().filter(entry -> entry.id() == userId).findFirst().orElse(null);
        if (user == null) throw invalid("业务人员不存在");
        Map<String, Role> roles = new HashMap<>();
        overview.roles().forEach(role -> roles.put(role.key(), role));
        Map<Long, Department> departments = new HashMap<>();
        overview.departments().forEach(department -> departments.put(department.id(), department));
        List<GrantSource> sources = new ArrayList<>();
        for (Assignment assignment : user.assignments()) {
            Role role = roles.get(assignment.roleKey());
            Department department = assignment.departmentId() == null ? null : departments.get(assignment.departmentId());
            if (role == null) continue;
            boolean effective = user.enabled() && role.enabled()
                    && (role.platform() ? department == null : department != null && department.enabled());
            for (String permission : role.permissions()) {
                sources.add(new GrantSource(permission, assignment.id(), role.key(), role.name(),
                        department == null ? null : department.id(), department == null ? "平台" : department.name(),
                        department == null || department.allBuildings(),
                        department == null ? List.of() : department.buildings(), effective));
            }
        }
        return sources;
    }

    @Transactional
    public void updateMenu(String pageKey, MenuDraft draft) {
        Menu before = overview().menus().stream().filter(entry -> entry.key().equals(pageKey)).findFirst().orElse(null);
        if (before == null) throw invalid("菜单必须是已注册页面");
        if ("business-administration".equals(pageKey) && !draft.enabled()) {
            throw invalid("系统管理入口不能隐藏");
        }
        String icon = draft.icon() == null ? "" : draft.icon().trim();
        if (icon.length() > 40 || draft.order() < 0 || draft.order() > 10_000) throw invalid("菜单图标或顺序无效");
        jdbc.update("""
                UPDATE system_menu SET label=?,group_key=?,icon=?,sort_order=?,enabled=? WHERE page_key=?
                """, name(draft.label(), 80, "菜单名称"), name(draft.group(), 40, "菜单分组"),
                icon, draft.order(), draft.enabled(), pageKey);
        Menu after = overview().menus().stream().filter(entry -> entry.key().equals(pageKey)).findFirst().orElseThrow();
        audit("update", "menu", pageKey, before, after);
    }

    @Transactional
    public void createDictionaryType(DictionaryTypeDraft draft) {
        String key = key(draft.key(), 60, "字典类型编码");
        try {
            jdbc.update("INSERT INTO system_dict_type(type_key,name,enabled) VALUES (?,?,?)",
                    key, name(draft.name(), 80, "字典类型名称"), draft.enabled());
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(ResultCode.DATA_EXISTS, "字典类型已存在");
        }
        audit("create", "dictionary_type", key, null, dictionaryType(key));
    }

    @Transactional
    public void updateDictionaryType(String key, DictionaryTypeEdit draft) {
        DictionaryType before = dictionaryType(key);
        if (before == null) throw invalid("字典类型不存在");
        jdbc.update("UPDATE system_dict_type SET name=?,enabled=? WHERE type_key=?",
                name(draft.name(), 80, "字典类型名称"), draft.enabled(), key);
        audit("update", "dictionary_type", key, before, dictionaryType(key));
    }

    @Transactional
    public long createDictionaryItem(DictionaryItemDraft draft) {
        DictionaryType type = dictionaryType(draft.typeKey());
        if (type == null) throw invalid("字典类型不存在");
        String itemKey = dictionaryKey(draft.key());
        if ("model_category".equals(type.key()) && !knownModelCategory(itemKey)) {
            throw invalid("型号类别必须是现有器材规则支持的类别");
        }
        validOrder(draft.order());
        long id;
        try {
            id = jdbc.queryForObject("""
                    INSERT INTO system_dict_item(type_key,item_key,label,sort_order,enabled)
                    VALUES (?,?,?,?,?) RETURNING id
                    """, Long.class, type.key(), itemKey, name(draft.label(), 100, "字典项名称"),
                    draft.order(), draft.enabled());
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(ResultCode.DATA_EXISTS, "字典项编码已存在");
        }
        audit("create", "dictionary_item", Long.toString(id), null, dictionaryItem(id));
        return id;
    }

    @Transactional
    public void updateDictionaryItem(long id, DictionaryItemEdit draft) {
        DictionaryItem before = dictionaryItem(id);
        if (before == null) throw invalid("字典项不存在");
        validOrder(draft.order());
        jdbc.update("UPDATE system_dict_item SET label=?,sort_order=?,enabled=? WHERE id=?",
                name(draft.label(), 100, "字典项名称"), draft.order(), draft.enabled(), id);
        audit("update", "dictionary_item", Long.toString(id), before, dictionaryItem(id));
    }

    public List<DictionaryItem> enabledDictionary(String typeKey) {
        return jdbc.query("""
                SELECT i.id,i.type_key,i.item_key,i.label,i.sort_order,i.enabled FROM system_dict_item i
                JOIN system_dict_type t ON t.type_key=i.type_key AND t.enabled
                WHERE i.type_key=? AND i.enabled ORDER BY i.sort_order,i.id
                """, (row, index) -> new DictionaryItem(row.getLong(1), row.getString(2), row.getString(3),
                row.getString(4), row.getInt(5), row.getBoolean(6)), typeKey);
    }

    public boolean enabledModelCategory(String category) {
        return knownModelCategory(category)
                && enabledDictionary("model_category").stream().anyMatch(item -> item.key().equals(category));
    }

    private static boolean knownModelCategory(String category) {
        EquipmentCategoryEnum rule = EquipmentCategoryEnum.getByLabel(category);
        return rule != null && category.equals(rule.getLabel());
    }

    public PageResult<ManagementAudit> auditHistory(long current, long size, Long actorId,
                                                    String action, String targetType, String targetKey) {
        long page = Math.max(1, current);
        long limit = Math.max(1, Math.min(size, 100));
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (actorId != null) {
            where.append(" AND a.actor_id=?");
            args.add(actorId);
        }
        if (action != null && !action.isBlank()) {
            where.append(" AND a.action=?");
            args.add(action.trim());
        }
        if (targetType != null && !targetType.isBlank()) {
            where.append(" AND a.target_type=?");
            args.add(targetType.trim());
        }
        if (targetKey != null && !targetKey.isBlank()) {
            where.append(" AND POSITION(LOWER(?) IN LOWER(a.target_key))>0");
            args.add(targetKey.trim());
        }
        long total = jdbc.queryForObject("SELECT count(*) FROM system_management_audit a" + where,
                Long.class, args.toArray());
        args.add(limit);
        args.add((page - 1) * limit);
        List<ManagementAudit> rows = jdbc.query("""
                SELECT a.id,a.actor_id,COALESCE(u.real_name,u.username),a.action,a.target_type,a.target_key,
                       a.before_json::text,a.after_json::text,a.changed_at
                FROM system_management_audit a JOIN app_user u ON u.id=a.actor_id
                """ + where + " ORDER BY a.changed_at DESC,a.id DESC LIMIT ? OFFSET ?",
                (row, index) -> new ManagementAudit(row.getLong(1), row.getLong(2), row.getString(3),
                row.getString(4), row.getString(5), row.getString(6), row.getString(7),
                row.getString(8), row.getTimestamp(9).toLocalDateTime()), args.toArray());
        return new PageResult<>(page, limit, total, (total + limit - 1) / limit, rows);
    }

    private void replaceRolePermissions(String roleKey, List<String> permissions) {
        for (String permission : permissions) {
            jdbc.update("INSERT INTO system_role_permission(role_key,permission_key) VALUES (?,?)", roleKey, permission);
        }
    }

    private List<String> businessPermissions(List<String> requested) {
        if (requested == null || requested.size() > 100) throw invalid("请选择角色动作权限");
        List<String> distinct = requested.stream().distinct().toList();
        if (distinct.size() != requested.size()) throw invalid("动作权限不可重复");
        for (String permission : distinct) {
            if (!BusinessPermissionCatalog.contains(permission) || BusinessPermissionCatalog.platform(permission)) {
                throw invalid("业务角色不能拥有平台权限或未知动作");
            }
        }
        return distinct;
    }

    private List<String> validBuildings(boolean allBuildings, List<String> requested) {
        if (requested == null || requested.size() > 200 || (allBuildings && !requested.isEmpty())
                || (!allBuildings && requested.isEmpty())) throw invalid("请选择有效的楼栋范围");
        List<String> distinct = requested.stream().distinct().toList();
        if (distinct.size() != requested.size()) throw invalid("楼栋不可重复");
        for (String building : distinct) {
            if (building == null || !Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(
                      SELECT 1 FROM site_building WHERE name=? AND deleted=0 AND enabled=true
                      UNION ALL
                      SELECT 1 FROM placement_location WHERE building=? AND deleted=0
                    )
                    """, Boolean.class, building, building))) throw invalid("楼栋必须来自已启用楼栋或现有点位");
        }
        return distinct;
    }

    private void replaceBuildings(long id, List<String> buildings) {
        jdbc.update("DELETE FROM system_department_building WHERE department_id=?", id);
        for (String building : buildings) {
            jdbc.update("INSERT INTO system_department_building(department_id,building) VALUES (?,?)", id, building);
        }
    }

    private Role role(String key) {
        return overview().roles().stream().filter(entry -> entry.key().equals(key)).findFirst().orElse(null);
    }

    private Department department(long id) {
        return overview().departments().stream().filter(entry -> entry.id() == id).findFirst().orElse(null);
    }

    private User user(long id) {
        return overview().users().stream().filter(entry -> entry.id() == id).findFirst().orElse(null);
    }

    private DictionaryType dictionaryType(String key) {
        return overview().dictionaryTypes().stream().filter(entry -> entry.key().equals(key)).findFirst().orElse(null);
    }

    private DictionaryItem dictionaryItem(long id) {
        return overview().dictionaryItems().stream().filter(entry -> entry.id() == id).findFirst().orElse(null);
    }

    private void audit(String action, String type, String key, Object before, Object after) {
        jdbc.update("""
                INSERT INTO system_management_audit(actor_id,action,target_type,target_key,before_json,after_json)
                VALUES (?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb))
                """, BusinessActor.currentId(), action, type, key, encode(before), encode(after));
    }

    private String encode(Object value) {
        try {
            return value == null ? null : json.writeValueAsString(value);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("无法记录系统管理操作", error);
        }
    }

    private static String key(String value, int length, String label) {
        if (value == null || !value.matches("[A-Za-z0-9_.-]{2," + length + "}")) {
            throw invalid(label + "只能使用 2 至 " + length + " 位字母、数字、点、下划线或短横线");
        }
        return value;
    }

    private static String name(String value, int length, String label) {
        if (value == null || value.isBlank() || value.length() > length) throw invalid(label + "不能为空或过长");
        return value.trim();
    }

    private static String dictionaryKey(String value) {
        if (value == null || !value.matches("[\\p{L}\\p{N}_-]{1,60}")) throw invalid("字典项编码无效");
        return value;
    }

    private static void validOrder(int order) {
        if (order < 0 || order > 10_000) throw invalid("排序值无效");
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ResultCode.PARAM_ERROR, message);
    }

    public record Overview(List<Role> roles, List<Department> departments, List<User> users,
                           List<Permission> permissions, List<String> buildings, List<Menu> menus,
                           List<DictionaryType> dictionaryTypes, List<DictionaryItem> dictionaryItems) {}
    public record Role(String key, String name, boolean enabled, boolean platform, List<String> permissions) {}
    public record Department(long id, String name, boolean enabled, boolean allBuildings,
                             List<String> buildings, Long legacyUserId) {}
    public record User(long id, String username, String realName, boolean enabled, String legacyRole,
                       List<Assignment> assignments) {}
    public record Assignment(long id, Long departmentId, String roleKey) {}
    public record Permission(String key, String label, boolean platform) {}
    public record Menu(String key, String label, String group, String icon, int order, boolean enabled) {}
    public record DictionaryType(String key, String name, boolean enabled) {}
    public record DictionaryItem(long id, String typeKey, String key, String label, int order, boolean enabled) {}
    public record GrantSource(String permission, long assignmentId, String roleKey, String roleName,
                              Long departmentId, String departmentName, boolean allBuildings,
                              List<String> buildings, boolean effective) {}
    public record RoleDraft(String key, String name, boolean enabled, List<String> permissions) {}
    public record RoleEdit(String name, boolean enabled, List<String> permissions) {}
    public record DepartmentDraft(String name, boolean enabled, boolean allBuildings, List<String> buildings) {}
    public record UserDraft(String username, String realName) {}
    public record UserEdit(String realName, boolean enabled) {}
    public record AssignmentDraft(Long departmentId, String roleKey) {}
    public record MenuDraft(String label, String group, String icon, int order, boolean enabled) {}
    public record DictionaryTypeDraft(String key, String name, boolean enabled) {}
    public record DictionaryTypeEdit(String name, boolean enabled) {}
    public record DictionaryItemDraft(String typeKey, String key, String label, int order, boolean enabled) {}
    public record DictionaryItemEdit(String label, int order, boolean enabled) {}
    public record ManagementAudit(long id, long actorId, String actorName, String action,
                                  String targetType, String targetKey, String beforeJson, String afterJson,
                                  java.time.LocalDateTime changedAt) {}
}
