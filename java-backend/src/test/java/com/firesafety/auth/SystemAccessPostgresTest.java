package com.firesafety.auth;

import com.firesafety.dto.FacilityCase;
import com.firesafety.mapper.PurchaseOrderMapper;
import com.firesafety.mapper.TodoMapper;
import com.firesafety.service.FacilityCaseService;
import com.firesafety.service.FacilityTopologyService;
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

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real PostgreSQL, real controllers/services and a controlled identity-service boundary. */
@EnabledIfEnvironmentVariable(named = "SYSTEM_ACCESS_TEST_URL", matches = ".+")
@SpringBootTest(properties = {"firesafety.init.enabled=true", "firesafety.init.insert-sample-data=false",
        "firesafety.mcp-token=system-access-test-key"})
@AutoConfigureMockMvc
@Transactional
class SystemAccessPostgresTest {
    private static final String COOKIE = "myagent_session=access-qa";
    private static final List<String> READ_PERMISSIONS = List.of("equipment.view", "inspection.view",
            "remediation.view", "todo.view", "request.view", "order.view", "dashboard.view", "facility.view");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        String url = System.getenv("SYSTEM_ACCESS_TEST_URL");
        if (url == null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/access_qa(?:\\?.*)?")) {
            throw new IllegalArgumentException("System access integration tests require the isolated access_qa database");
        }
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> System.getenv("SYSTEM_ACCESS_TEST_USER"));
        properties.add("spring.datasource.password", () -> System.getenv("SYSTEM_ACCESS_TEST_PASSWORD"));
    }

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PurchaseOrderMapper orders;
    @Autowired
    private TodoMapper todos;
    @Autowired
    private SystemAccessMigration migration;
    @Autowired
    private BusinessScopeDirectory scopes;
    @Autowired
    private MockMvc mvc;
    @Autowired
    private FacilityTopologyService topology;
    @Autowired
    private FacilityCaseService facilities;
    @MockBean
    private BusinessSessions sessions;

    @Test
    void listRowsExposeTheSamePointUsedByScopedActions() {
        long pointA = point("A-" + key());
        long pointB = point("B-" + key());
        long requestA = purchase(user("purchaser", true, false), pointA);
        long requestB = purchase(user("purchaser", true, false), pointB);
        long orderA = jdbc.queryForObject("""
                INSERT INTO purchase_order(order_number,request_id,status)
                VALUES (?,?,30) RETURNING id
                """, Long.class, "QA-" + key(), requestA);
        long orderB = jdbc.queryForObject("""
                INSERT INTO purchase_order(order_number,request_id,status)
                VALUES (?,?,30) RETURNING id
                """, Long.class, "QA-" + key(), requestB);
        var allOrders = orders.selectPageWithTarget(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 100),
                30, null, null).getRecords();
        assertThat(allOrders).filteredOn(order -> order.getId().equals(orderA))
                .singleElement().extracting(order -> order.getTargetLocationId()).isEqualTo(pointA);
        assertThat(allOrders).filteredOn(order -> order.getId().equals(orderB))
                .singleElement().extracting(order -> order.getTargetLocationId()).isEqualTo(pointB);
        var scopedOrders = orders.selectPageWithTarget(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 100),
                30, null, List.of(pointB)).getRecords();
        assertThat(scopedOrders).extracting(order -> order.getId()).contains(orderB).doesNotContain(orderA);

        long model = jdbc.queryForObject("SELECT model_id FROM purchase_request WHERE id = ?", Long.class, requestA);
        long item = jdbc.queryForObject("""
                INSERT INTO equipment_item(equipment_no,model_id,location_id,status,expire_at)
                VALUES (?,?,?,30,current_date + 365) RETURNING id
                """, Long.class, "QA-" + key(), model, pointA);
        long todo = jdbc.queryForObject("""
                INSERT INTO todo(item_id,todo_type,due_date) VALUES (?,'INSPECTION',current_date) RETURNING id
                """, Long.class, item);
        var todoRows = todos.selectViewPage(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 100),
                0, null, null, null).getRecords();
        assertThat(todoRows).filteredOn(row -> row.getId().equals(todo))
                .singleElement().extracting(row -> row.getLocationId()).isEqualTo(pointA);
    }

    @Test
    void migratesEveryLegacyRoleWithoutWideningItsActionsOrBuildings() {
        long pointA = point("A-" + key());
        long pointB = point("B-" + key());
        String buildingA = building(pointA);
        Map<String, List<String>> writePermissions = Map.of(
                "inspector", List.of("inspection.submit", "remediation.work", "todo.handle", "request.create",
                        "facility.report", "facility.work"),
                "purchaser", List.of("request.create", "request.convert", "order.receive"),
                "safety_officer", List.of("equipment.dispose", "equipment.scrap", "remediation.assign",
                        "remediation.work", "remediation.review", "request.create", "request.approve",
                        "facility.report", "facility.replay", "facility.verify", "facility.plan", "facility.approve",
                        "facility.execute", "facility.work", "facility.restore", "facility.close"));
        for (var entry : writePermissions.entrySet()) {
            long userId = user(entry.getKey(), true, false);
            jdbc.update("INSERT INTO business_user_building_scope(user_id,building) VALUES (?,?)", userId, buildingA);
            migration.initialize();

            BusinessAuthority authority = scopes.authority(new BusinessActor(userId, entry.getKey()));
            List<String> expected = new ArrayList<>(READ_PERMISSIONS);
            expected.addAll(entry.getValue());
            assertThat(authority.permissions()).containsExactlyInAnyOrderElementsOf(expected);
            for (String action : expected) {
                assertThat(authority.allows(action, pointA)).as(entry.getKey() + " " + action + " A").isTrue();
                assertThat(authority.allows(action, pointB)).as(entry.getKey() + " " + action + " B").isFalse();
            }
            assertThat(authority.allows("system.manage")).isFalse();
        }

        long unrestricted = user("inspector", false, false);
        long administrator = user("admin", true, false);
        migration.initialize();
        assertThat(scopes.authority(new BusinessActor(unrestricted, "inspector")).scope("inspection.submit").restricted())
                .isFalse();
        var admin = scopes.authority(new BusinessActor(administrator, "admin"));
        assertThat(admin.allows("system.manage")).isTrue();
        assertThat(admin.allows("request.approve", pointA)).isTrue();
        assertThat(admin.allows("request.approve", pointB)).isTrue();
    }

    @Test
    void restartingMigrationPreservesRevokedAssignmentsAndCoreRoleGrants() {
        long userId = user("safety_officer", false, false);
        migration.initialize();
        jdbc.update("DELETE FROM system_assignment WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM system_role_permission WHERE role_key = 'safety_officer' AND permission_key = 'request.approve'");
        jdbc.update("DELETE FROM system_role_permission WHERE role_key = 'admin' AND permission_key = 'system.manage'");
        jdbc.update("UPDATE system_permission SET platform = true, label = 'Old catalogue label' WHERE permission_key = 'facility.catalog.manage'");
        migration.initialize();
        migration.initialize();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM system_assignment WHERE user_id = ?", Long.class, userId))
                .isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM system_role_permission
                WHERE (role_key = 'safety_officer' AND permission_key = 'request.approve')
                   OR (role_key = 'admin' AND permission_key = 'system.manage')
                """, Long.class)).isZero();
        assertThat(scopes.authority(new BusinessActor(userId, "safety_officer")).permissions()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT platform FROM system_permission WHERE permission_key = 'facility.catalog.manage'",
                Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("SELECT label FROM system_permission WHERE permission_key = 'facility.catalog.manage'",
                String.class)).isEqualTo("管理消防设施档案");
    }

    @Test
    void anAdminRoleKeyWithBusinessScopeCannotBecomeAGlobalAdministrator() {
        long pointA = point("A-" + key());
        long pointB = point("B-" + key());
        long departmentUser = user("admin", true, true);
        long unscopedUser = user("admin", false, true);
        jdbc.update("UPDATE system_role SET platform = false WHERE role_key = 'admin'");
        assign(departmentUser, department(building(pointB)), "admin");
        jdbc.update("INSERT INTO system_assignment(user_id,role_key) VALUES (?,'admin')", unscopedUser);

        var actor = new BusinessActor(departmentUser, "admin");
        var authority = scopes.authority(actor);
        assertThat(authority.allows("request.approve", pointA)).isFalse();
        assertThat(authority.allows("request.approve", pointB)).isTrue();
        assertThat(authority.allows("system.manage")).isFalse();
        assertThat(scopes.access(actor).platformAdmin()).isFalse();
        assertThat(scopes.assignees("facility.work", pointA)).extracting(BusinessScopeDirectory.Assignee::id)
                .doesNotContain(departmentUser, unscopedUser);
        assertThat(scopes.assignees("facility.work", pointB)).extracting(BusinessScopeDirectory.Assignee::id)
                .contains(departmentUser).doesNotContain(unscopedUser);
        assertThat(scopes.authority(new BusinessActor(unscopedUser, "admin")).permissions()).isEmpty();
        assertThat(scopes.access(new BusinessActor(unscopedUser, "admin")).platformAdmin()).isFalse();
    }

    @Test
    void combinesReadScopesButKeepsApprovalInTheSameDepartmentAssignment() throws Exception {
        CrossDepartment fixture = crossDepartmentUser();
        long requestA = purchase(fixture.userId(), fixture.pointA());
        long requestB = purchase(fixture.userId(), fixture.pointB());
        identity(fixture.userId());

        mvc.perform(get("/api/purchase-requests/page").header("Cookie", COOKIE).param("size", "100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(2));
        mvc.perform(post("/api/purchase-requests/{id}/approve", requestA).header("Cookie", COOKIE)
                        .param("role", "admin").param("approverId", "1").param("user_id", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        assertThat(requestStatus(requestA)).isEqualTo(10);

        mvc.perform(post("/api/purchase-requests/{id}/approve", requestB).header("Cookie", COOKIE)
                        .param("approverId", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertThat(requestStatus(requestB)).isEqualTo(20);
        assertThat(jdbc.queryForObject("SELECT approver_id FROM purchase_request WHERE id = ?", Long.class, requestB))
                .isEqualTo(fixture.userId());
    }

    @Test
    void departmentDisableAndAssignmentRemovalAffectTheNextRequest() throws Exception {
        CrossDepartment fixture = crossDepartmentUser();
        purchase(fixture.userId(), fixture.pointA());
        long requestB = purchase(fixture.userId(), fixture.pointB());
        identity(fixture.userId());

        jdbc.update("UPDATE system_department SET enabled = false WHERE id = ?", fixture.manageDepartment());
        mvc.perform(get("/api/purchase-requests/page").header("Cookie", COOKIE))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1));
        mvc.perform(post("/api/purchase-requests/{id}/approve", requestB).header("Cookie", COOKIE))
                .andExpect(status().isForbidden());
        jdbc.update("UPDATE system_department SET enabled = true WHERE id = ?", fixture.manageDepartment());
        jdbc.update("DELETE FROM system_assignment WHERE user_id = ? AND department_id = ?",
                fixture.userId(), fixture.manageDepartment());
        mvc.perform(post("/api/purchase-requests/{id}/approve", requestB).header("Cookie", COOKIE))
                .andExpect(status().isForbidden());
        assertThat(requestStatus(requestB)).isEqualTo(10);
    }

    @Test
    void roleDisableAndAccountDisableOverrideTheStillValidSessionIdentity() throws Exception {
        CrossDepartment fixture = crossDepartmentUser();
        purchase(fixture.userId(), fixture.pointA());
        long requestB = purchase(fixture.userId(), fixture.pointB());
        identity(fixture.userId());

        jdbc.update("UPDATE system_role SET enabled = false WHERE role_key = ?", fixture.manageRole());
        mvc.perform(post("/api/purchase-requests/{id}/approve", requestB).header("Cookie", COOKIE))
                .andExpect(status().isForbidden());
        jdbc.update("UPDATE app_user SET status = 2 WHERE id = ?", fixture.userId());
        mvc.perform(get("/api/purchase-requests/page").header("Cookie", COOKIE))
                .andExpect(status().isForbidden());
        assertThat(requestStatus(requestB)).isEqualTo(10);
    }

    @Test
    void signedMcpReadsUseTheCurrentActionScopeAndLoseRevokedPermissions() throws Exception {
        CrossDepartment fixture = crossDepartmentUser();
        purchase(fixture.userId(), fixture.pointA());
        purchase(fixture.userId(), fixture.pointB());
        when(sessions.resolveReadGrant("signed-qa-read-grant")).thenReturn(new BusinessActor(fixture.userId(), "inspector"));

        mvc.perform(get("/api/purchase-requests/page").header("X-Firesafety-Mcp", "system-access-test-key")
                        .header("X-Firesafety-Read-Grant", "signed-qa-read-grant"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(2));
        jdbc.update("DELETE FROM system_role_permission WHERE role_key IN (?, ?) AND permission_key = 'request.view'",
                fixture.readRole(), fixture.manageRole());
        mvc.perform(get("/api/purchase-requests/page").header("X-Firesafety-Mcp", "system-access-test-key")
                        .header("X-Firesafety-Read-Grant", "signed-qa-read-grant").param("role", "admin"))
                .andExpect(status().isForbidden());
    }

    @Test
    void existingBuildingScopeEditorUpdatesTheMigratedDepartment() {
        long pointA = point("A-" + key());
        long pointB = point("B-" + key());
        long userId = user("inspector", true, false);
        jdbc.update("INSERT INTO business_user_building_scope(user_id,building) VALUES (?,?)", userId, building(pointA));
        migration.initialize();
        scopes.replace(userId, true, List.of(building(pointB)));

        var authority = scopes.authority(new BusinessActor(userId, "inspector"));
        assertThat(authority.scope("inspection.submit").locationIds()).containsExactly(pointB);
        assertThat(authority.allows("inspection.submit", pointA)).isFalse();
    }

    @Test
    void assigneesFollowCustomWorkGrantsAndLiveAssignmentState() {
        long pointA = point("A-" + key());
        long pointB = point("B-" + key());
        long userId = user("purchaser", true, true);
        String workRole = "worker_" + key();
        List<String> actions = List.of("facility.work", "remediation.work");
        role(workRole, actions);
        long department = department(building(pointB));
        assign(userId, department, workRole);

        for (String action : actions) {
            assertThat(scopes.assignees(action, pointA)).isEmpty();
            assertThat(scopes.assignees(action, pointB)).extracting(BusinessScopeDirectory.Assignee::id)
                    .containsExactly(userId);
        }
        jdbc.update("DELETE FROM system_assignment WHERE user_id = ? AND department_id = ?", userId, department);
        for (String action : actions) {
            assertThat(scopes.assignees(action, pointB)).isEmpty();
        }
        assign(userId, department, workRole);
        jdbc.update("UPDATE system_role SET enabled = false WHERE role_key = ?", workRole);
        assertThat(scopes.assignees("facility.work", pointB)).isEmpty();
        jdbc.update("UPDATE system_role SET enabled = true WHERE role_key = ?", workRole);
        jdbc.update("UPDATE system_department SET enabled = false WHERE id = ?", department);
        assertThat(scopes.assignees("facility.work", pointB)).isEmpty();
        jdbc.update("UPDATE system_department SET enabled = true WHERE id = ?", department);
        jdbc.update("UPDATE app_user SET status = 2 WHERE id = ?", userId);
        assertThat(scopes.assignees("facility.work", pointB)).isEmpty();
    }

    @Test
    void facilityDetailActionsFollowTheSpecificBuildingGrantInsteadOfLegacyRole() throws Exception {
        CrossDepartment fixture = crossDepartmentUser();
        jdbc.update("INSERT INTO system_role_permission(role_key,permission_key) VALUES (?,'facility.view')", fixture.readRole());
        jdbc.update("INSERT INTO system_role_permission(role_key,permission_key) VALUES (?,'facility.view')", fixture.manageRole());
        jdbc.update("INSERT INTO system_role_permission(role_key,permission_key) VALUES (?,'facility.plan')", fixture.manageRole());
        long caseA = verifiedFault(fixture.userId(), fixture.pointA());
        long caseB = verifiedFault(fixture.userId(), fixture.pointB());
        identity(fixture.userId());

        mvc.perform(get("/api/facility-cases/{id}", caseA).header("Cookie", COOKIE))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.allowedActions").isEmpty());
        mvc.perform(get("/api/facility-cases/{id}", caseB).header("Cookie", COOKIE))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.allowedActions.length()").value(1))
                .andExpect(jsonPath("$.data.allowedActions[0]").value("PLAN"));
        jdbc.update("DELETE FROM system_role_permission WHERE role_key = ? AND permission_key = 'facility.plan'", fixture.manageRole());
        mvc.perform(get("/api/facility-cases/{id}", caseB).header("Cookie", COOKIE))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.allowedActions").isEmpty());
    }

    private CrossDepartment crossDepartmentUser() {
        long pointA = point("A-" + key());
        long pointB = point("B-" + key());
        long userId = user("inspector", true, true);
        String readRole = "reader_" + key();
        String manageRole = "approver_" + key();
        role(readRole, List.of("request.view"));
        role(manageRole, List.of("request.view", "request.approve"));
        long readDepartment = department(building(pointA));
        long manageDepartment = department(building(pointB));
        assign(userId, readDepartment, readRole);
        assign(userId, manageDepartment, manageRole);
        return new CrossDepartment(userId, readDepartment, manageDepartment, readRole, manageRole, pointA, pointB);
    }

    private void identity(long userId) {
        when(sessions.resolve(COOKIE)).thenReturn(new BusinessActor(userId, "inspector"));
    }

    private long user(String role, boolean restricted, boolean migrated) {
        return jdbc.queryForObject("""
                INSERT INTO app_user(username,password,real_name,role,limit_to_buildings,system_access_migrated)
                VALUES (?,'test-only','Access QA',?,?,?) RETURNING id
                """, Long.class, "qa_" + key(), role, restricted, migrated);
    }

    private long point(String building) {
        return jdbc.queryForObject("""
                INSERT INTO placement_location(location_code,name,building) VALUES (?,'Access QA',?) RETURNING id
                """, Long.class, "QA-" + key(), building);
    }

    private String building(long point) {
        return jdbc.queryForObject("SELECT building FROM placement_location WHERE id = ?", String.class, point);
    }

    private void role(String role, List<String> permissions) {
        jdbc.update("INSERT INTO system_role(role_key,name,platform) VALUES (?, ?, false)", role, role);
        for (String permission : permissions) {
            jdbc.update("INSERT INTO system_role_permission(role_key,permission_key) VALUES (?,?)", role, permission);
        }
    }

    private long department(String building) {
        long id = jdbc.queryForObject("INSERT INTO system_department(name) VALUES (?) RETURNING id", Long.class, "QA " + key());
        jdbc.update("INSERT INTO system_department_building(department_id,building) VALUES (?,?)", id, building);
        return id;
    }

    private void assign(long userId, long department, String role) {
        jdbc.update("INSERT INTO system_assignment(user_id,department_id,role_key) VALUES (?,?,?)", userId, department, role);
    }

    private long purchase(long userId, long point) {
        long model = jdbc.queryForObject("INSERT INTO equipment_model(model_code,name) VALUES (?,'Access QA') RETURNING id",
                Long.class, "QA-" + key());
        return jdbc.queryForObject("""
                INSERT INTO purchase_request(request_no,model_id,target_location_id,applicant_id)
                VALUES (?,?,?,?) RETURNING id
                """, Long.class, "QA-" + key(), model, point, userId);
    }

    private int requestStatus(long id) {
        return jdbc.queryForObject("SELECT status FROM purchase_request WHERE id = ?", Integer.class, id);
    }

    private long verifiedFault(long actor, long point) {
        var system = topology.createSystem(point, "FAS", "Access QA alarm system");
        var circuit = topology.createCircuit(system.id(), "C1", "Access QA circuit");
        var area = topology.createArea(system.id(), "A1", "Access QA protected area", "1");
        topology.replaceCoverage(system.id(), circuit.id(), List.of(area.id()), 0L);
        var reported = facilities.report(new FacilityCase.FaultRequest(system.id(), List.of(circuit.id()),
                "Access QA fault", LocalDateTime.now().minusMinutes(1), null), false, actor);
        var selected = reported.candidates().stream().map(candidate -> new FacilityCase.Selection(
                candidate.circuitId(), candidate.areaId(), candidate.coverageVersion())).toList();
        return facilities.verify(reported.summary().id(), new FacilityCase.VerifyRequest(selected, "Access QA verification"), actor)
                .summary().id();
    }

    private static String key() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private record CrossDepartment(long userId, long readDepartment, long manageDepartment,
                                   String readRole, String manageRole, long pointA, long pointB) {
    }
}
