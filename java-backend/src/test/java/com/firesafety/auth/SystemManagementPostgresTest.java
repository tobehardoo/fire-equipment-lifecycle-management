package com.firesafety.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.service.SystemManagementService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Edits grants through HTTP, then reads the actual permission query in isolated PostgreSQL. */
@EnabledIfEnvironmentVariable(named = "SYSTEM_MANAGEMENT_TEST_URL", matches = ".+")
@SpringBootTest(properties = {"firesafety.init.enabled=true", "firesafety.init.insert-sample-data=false",
        "firesafety.mcp-token=system-management-test-key"})
@AutoConfigureMockMvc
@Transactional
class SystemManagementPostgresTest {
    private static final String COOKIE = "myagent_session=management-qa";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        String url = System.getenv("SYSTEM_MANAGEMENT_TEST_URL");
        if (url == null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/management_qa(?:\\?.*)?")) {
            throw new IllegalArgumentException("Management tests require isolated management_qa database");
        }
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> System.getenv("SYSTEM_MANAGEMENT_TEST_USER"));
        properties.add("spring.datasource.password", () -> System.getenv("SYSTEM_MANAGEMENT_TEST_PASSWORD"));
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired BusinessScopeDirectory scopes;
    @Autowired SystemManagementService management;
    @MockBean BusinessSessions sessions;

    @Test
    void roleDepartmentAssignmentAndDisableTakeEffectImmediately() throws Exception {
        long admin = admin();
        String suffix = key();
        String role = "qa_role_" + suffix;
        String building = "QA-B-" + suffix;
        long location = jdbc.queryForObject("INSERT INTO placement_location(location_code,name,building) VALUES (?,'QA',?) RETURNING id",
                Long.class, "QA-" + suffix, building);
        long otherLocation = jdbc.queryForObject("INSERT INTO placement_location(location_code,name,building) VALUES (?,'QA',?) RETURNING id",
                Long.class, "QA-X-" + suffix, "QA-C-" + suffix);

        write(post("/api/system-management/roles"),
                new SystemManagementService.RoleDraft(role, "巡检 QA", true, List.of("inspection.view", "inspection.submit")))
                .andExpect(status().isOk());
        long department = id(write(post("/api/system-management/departments"),
                new SystemManagementService.DepartmentDraft("QA 部门 " + suffix, true, false, List.of(building)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long person = id(write(post("/api/system-management/users"),
                new SystemManagementService.UserDraft("qa_" + suffix, "QA 人员"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(jdbc.queryForObject("SELECT status FROM app_user WHERE id=?", Integer.class, person)).isEqualTo(2);

        write(put("/api/system-management/users/{id}/assignments", person),
                List.of(new SystemManagementService.AssignmentDraft(department, role)))
                .andExpect(status().isOk());
        assertThat(scopes.authority(new BusinessActor(person, "inspector")).permissions()).isEmpty();
        write(put("/api/system-management/users/{id}", person),
                new SystemManagementService.UserEdit("QA 人员", true)).andExpect(status().isOk());
        assertThat(scopes.authority(new BusinessActor(person, "inspector")).allows("inspection.submit", location)).isTrue();
        assertThat(scopes.authority(new BusinessActor(person, "inspector")).allows("inspection.submit", otherLocation)).isFalse();
        assertThat(management.grantSources(person)).anyMatch(source -> source.permission().equals("inspection.submit")
                && source.effective() && source.buildings().contains(building));

        write(put("/api/system-management/roles/{key}", role),
                new SystemManagementService.RoleEdit("巡检 QA", false, List.of("inspection.view", "inspection.submit")))
                .andExpect(status().isOk());
        assertThat(scopes.authority(new BusinessActor(person, "inspector")).permissions()).isEmpty();
        write(put("/api/system-management/roles/{key}", role),
                new SystemManagementService.RoleEdit("巡检 QA", true, List.of("inspection.view", "inspection.submit")))
                .andExpect(status().isOk());
        write(put("/api/system-management/departments/{id}", department),
                new SystemManagementService.DepartmentDraft("QA 部门 " + suffix, false, false, List.of(building)))
                .andExpect(status().isOk());
        assertThat(scopes.authority(new BusinessActor(person, "inspector")).permissions()).isEmpty();

        mvc.perform(get("/api/system-management/management-audit").header("Cookie", COOKIE))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(8));
        mvc.perform(get("/api/system-management/management-audit").header("Cookie", COOKIE)
                        .param("actorId", Long.toString(admin)).param("action", "update")
                        .param("targetType", "role").param("targetKey", role).param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.pages").value(2))
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andExpect(jsonPath("$.data.records[0].targetKey").value(role));
        mvc.perform(get("/api/system-management/management-audit").header("Cookie", COOKIE)
                        .param("actorId", Long.toString(admin)).param("action", "update")
                        .param("targetType", "role").param("targetKey", role).param("size", "1")
                        .param("current", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.records.length()").value(1));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM system_management_audit WHERE actor_id=?", Long.class, admin))
                .isEqualTo(8);
    }

    @Test
    void rejectsPlatformPermissionAndSelfLockoutAndPersistsPresentation() throws Exception {
        long admin = admin();
        String suffix = key();
        write(post("/api/system-management/roles"),
                new SystemManagementService.RoleDraft("qa_" + suffix, "错误角色", true, List.of("system.manage")))
                .andExpect(jsonPath("$.code").value(400));
        write(put("/api/system-management/users/{id}/assignments", admin), List.of())
                .andExpect(jsonPath("$.code").value(400));
        write(put("/api/system-management/users/{id}", admin),
                new SystemManagementService.UserEdit("管理员", false)).andExpect(jsonPath("$.code").value(400));

        write(put("/api/system-management/menus/{key}", "equipment"),
                new SystemManagementService.MenuDraft("器材清单", "资产", "box", 3, true)).andExpect(status().isOk());
        mvc.perform(get("/api/access/me").header("Cookie", COOKIE))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.menus[0].label").value("器材清单"));
        write(post("/api/system-management/dictionary-types"),
                new SystemManagementService.DictionaryTypeDraft("qa_" + suffix, "QA 字典", true)).andExpect(status().isOk());
        write(post("/api/system-management/dictionary-items"),
                new SystemManagementService.DictionaryItemDraft("qa_" + suffix, "A", "选项 A", 1, true))
                .andExpect(status().isOk());
        mvc.perform(get("/api/system-management/dictionaries/{key}/enabled", "qa_" + suffix).header("Cookie", COOKIE))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].label").value("选项 A"));
    }

    @Test
    void modelCategoryDictionaryControlsNewModelSelectionWithoutChangingExistingModels() throws Exception {
        admin();
        String suffix = key();
        write(post("/api/system-management/dictionary-items"),
                new SystemManagementService.DictionaryItemDraft("model_category", "unsupported", "未知类别", 100, true))
                .andExpect(jsonPath("$.code").value(400));
        Map<String, Object> model = Map.of("modelCode", "QA-M-" + suffix, "name", "QA 灭火器",
                "category", "灭火器", "unit", "具", "purchasePrice", 100,
                "inspectionCycleDays", 365, "serviceLifeYears", 10, "requiresPressureTest", 0);
        long modelId = json.readTree(write(post("/api/equipment-models/create"), model)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data").path("id").asLong();
        Map<String, Object> invalidCycle = new HashMap<>(model);
        invalidCycle.put("modelCode", "QA-BAD-" + suffix);
        invalidCycle.put("inspectionCycleDays", -1);
        write(post("/api/equipment-models/create"), invalidCycle)
                .andExpect(jsonPath("$.code").value(400));
        long categoryId = jdbc.queryForObject("SELECT id FROM system_dict_item WHERE type_key='model_category' AND item_key='灭火器'",
                Long.class);
        write(put("/api/system-management/dictionary-items/{id}", categoryId),
                new SystemManagementService.DictionaryItemEdit("灭火器", 10, false)).andExpect(status().isOk());
        assertThat(management.enabledDictionary("model_category")).noneMatch(item -> item.key().equals("灭火器"));
        write(post("/api/equipment-models/create"), Map.of("modelCode", "QA-M2-" + suffix,
                "name", "新型号", "category", "灭火器", "unit", "具", "purchasePrice", 100,
                "inspectionCycleDays", 365, "serviceLifeYears", 10, "requiresPressureTest", 0))
                .andExpect(jsonPath("$.code").value(400));
        write(put("/api/equipment-models/update/{id}", modelId), model)
                .andExpect(status().isOk());
    }

    private long admin() {
        String suffix = key();
        long id = jdbc.queryForObject("""
                INSERT INTO app_user(username,password,real_name,role,system_access_migrated)
                VALUES (?,'test-only','QA 管理员','admin',true) RETURNING id
                """, Long.class, "qa_admin_" + suffix);
        jdbc.update("INSERT INTO system_assignment(user_id,department_id,role_key) VALUES (?,NULL,'admin')", id);
        when(sessions.resolve(COOKIE)).thenReturn(new BusinessActor(id, "admin"));
        return id;
    }

    private org.springframework.test.web.servlet.ResultActions write(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, Object payload) throws Exception {
        return mvc.perform(request.header("Cookie", COOKIE).contentType(APPLICATION_JSON)
                .content(json.writeValueAsBytes(payload)));
    }

    private long id(String response) throws Exception {
        JsonNode root = json.readTree(response);
        return root.path("data").asLong();
    }

    private static String key() { return UUID.randomUUID().toString().replace("-", "").substring(0, 12); }
}
