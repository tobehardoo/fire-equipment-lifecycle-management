package com.firesafety.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.firesafety.auth.BusinessDataScope;
import com.firesafety.auth.BusinessScopeDirectory;
import com.firesafety.auth.SystemAccessMigration;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.FacilityCase.*;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import javax.imageio.ImageIO;
import javax.sql.DataSource;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FacilityCasePostgresTest {
    private static PostgreSQLContainer<?> container;
    private static AnnotationConfigApplicationContext spring;
    private static JdbcTemplate jdbc;
    private static FacilityTopologyService topology;
    private static FacilityCaseService cases;
    private static SystemAccessMigration accessMigration;

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class Transactions {
    }

    @BeforeAll
    static void start() {
        String url = System.getenv("FACILITY_CASE_TEST_URL");
        String username = System.getenv("FACILITY_CASE_TEST_USER");
        String password = System.getenv("FACILITY_CASE_TEST_PASSWORD");
        if (url == null || url.isBlank()) {
            assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Requires isolated PostgreSQL");
            container = new PostgreSQLContainer<>("postgres:16-alpine");
            container.start();
            url = container.getJdbcUrl();
            username = container.getUsername();
            password = container.getPassword();
        }
        var dataSource = new DriverManagerDataSource(url, username, password);
        var schema = new ResourceDatabasePopulator(new ClassPathResource("db/schema.sql"),
                new ClassPathResource("db/enterprise.sql"), new ClassPathResource("db/facility-topology.sql"),
                new ClassPathResource("db/facility-operations.sql"), new ClassPathResource("db/system-access.sql"));
        schema.setSqlScriptEncoding("UTF-8");
        schema.execute(dataSource);

        spring = new AnnotationConfigApplicationContext();
        spring.registerBean(DataSource.class, () -> dataSource);
        spring.registerBean(DataSourceTransactionManager.class, () -> new DataSourceTransactionManager(dataSource));
        spring.registerBean(JdbcTemplate.class, () -> new JdbcTemplate(dataSource));
        spring.registerBean(NamedParameterJdbcTemplate.class, () -> new NamedParameterJdbcTemplate(dataSource));
        spring.registerBean(ObjectMapper.class, () -> new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS));
        spring.register(Transactions.class, FacilityTopologyService.class, FacilityCaseQueries.class, FacilityCaseService.class,
                BusinessScopeDirectory.class, SystemAccessMigration.class);
        spring.refresh();
        jdbc = spring.getBean(JdbcTemplate.class);
        topology = spring.getBean(FacilityTopologyService.class);
        cases = spring.getBean(FacilityCaseService.class);
        accessMigration = spring.getBean(SystemAccessMigration.class);
        accessMigration.initialize();
    }

    @AfterEach
    void resetScope() {
        RequestContextHolder.resetRequestAttributes();
    }

    @AfterAll
    static void stop() {
        if (spring != null) {
            spring.close();
        }
        if (container != null) {
            container.close();
        }
    }

    @Test
    void verifiedFaultIsVisibleBeforeApprovalAndOnlyReleasedSourcesDisappear() {
        var demo = fixture();
        var reported = report(demo);
        long id = reported.summary().id();
        assertThat(area(demo.east()).openCount()).isZero();
        assertThat(cases.page(null, "FAULT", "INTAKE", 1, 100).getRecords()).extracting(Summary::id).contains(id);

        var verified = cases.verify(id, new VerifyRequest(selected(reported.candidates()), "现场核实"), demo.supervisor());
        assertThat(verified.summary().approvalStatus()).isEqualTo("UNSUBMITTED");
        assertThat(cases.page(null, "FAULT", "INTAKE", 1, 100).getRecords()).extracting(Summary::id).doesNotContain(id);
        assertThat(cases.page(null, "FAULT", "PLAN", 1, 100).getRecords()).extracting(Summary::id).contains(id);
        assertThat(cases.page(null, "FAULT", "WORK", 1, 100).getRecords()).extracting(Summary::id).contains(id);
        assertThat(area(demo.east()).openCount()).isEqualTo(2);
        assertThat(area(demo.west()).openCount()).isEqualTo(1);
        var pending = cases.plan(id, new PlanRequest(null, null, null, demo.worker(), "安排值班巡查",
                LocalDateTime.now().plusHours(2), null), demo.supervisor());
        assertThat(pending.summary().approvalStatus()).isEqualTo("PENDING");
        assertThat(area(demo.east()).sources()).allMatch(source -> source.approvalStatus().equals("PENDING"));
        cases.approve(id, new DecisionRequest(1, true, "同意"), demo.supervisor());

        var r1 = verified.impacts().stream().filter(item -> item.circuitId() == demo.r1()).map(Impact::id).toList();
        var r2 = verified.impacts().stream().filter(item -> item.circuitId() == demo.r2()).map(Impact::id).toList();
        cases.work(id, new WorkRequest(r1, "第一回路复验通过", true, null, null, null), demo.worker());
        assertThat(cases.page(null, "FAULT", "RESTORE", 1, 100).getRecords()).extracting(Summary::id).contains(id);
        assertThat(cases.page(null, "FAULT", "WORK", 1, 100).getRecords()).extracting(Summary::id).contains(id);
        assertThatThrownBy(() -> cases.restore(id, new RestoreRequest(r1, null), demo.worker()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("以外");
        assertThat(area(demo.east()).openCount()).isEqualTo(2);
        cases.restore(id, new RestoreRequest(r1, "通过"), demo.supervisor());
        assertThat(area(demo.west()).status()).isEqualTo("NO_ACTIVE_IMPACT");
        assertThat(area(demo.east()).status()).isEqualTo("AFFECTED");
        assertThat(area(demo.east()).sources()).extracting(BoardSource::status).containsExactly("RESTORED", "ACTIVE");
        assertThatThrownBy(() -> cases.close(id, new NoteRequest(null), demo.supervisor()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("未解除");
        cases.work(id, new WorkRequest(r2, "第二回路复验通过", true, null, null, null), demo.worker());
        cases.restore(id, new RestoreRequest(r2, "通过"), demo.supervisor());
        cases.close(id, new NoteRequest("归档"), demo.supervisor());
        assertThat(area(demo.east()).openCount()).isZero();
    }

    @Test
    void plannedApprovalKeepsItsOldVersionAndChangesStateOnlyOnInWindowExecution() {
        var demo = fixture();
        LocalDateTime today = LocalDateTime.now();
        var initial = cases.planned(new PlannedRequest(demo.facility(), List.of(demo.r2()), "下周检测",
                today.plusDays(7), today.plusDays(7).plusHours(2), demo.worker(), "提前安排", today.plusDays(8)),
                demo.supervisor());
        long id = initial.summary().id();
        cases.approve(id, new DecisionRequest(1, true, "同意初版"), demo.supervisor());
        assertThat(area(demo.east()).openCount()).isZero();
        assertThatThrownBy(() -> cases.execute(id, new ExecutionRequest(1, null), demo.supervisor()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("时间窗");
        var edited = cases.plan(id, new PlanRequest(selected(initial.candidates()), today.minusHours(1), today.plusDays(8),
                demo.worker(), "增加范围后重新排期", today.plusDays(8), null), demo.supervisor());
        assertThat(edited.versions()).extracting(Version::status).containsExactly("PENDING", "APPROVED");
        assertThat(edited.versions().get(1).impacts()).hasSize(1);
        assertThatThrownBy(() -> cases.execute(id, new ExecutionRequest(1, null), demo.supervisor()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("当前方案");
        cases.approve(id, new DecisionRequest(2, true, "同意第二版"), demo.supervisor());
        assertThat(area(demo.east()).openCount()).isZero();
        var executed = cases.execute(id, new ExecutionRequest(2, "现场已停用"), demo.supervisor());
        assertThat(executed.summary().actualStartedAt()).isNotNull();
        assertThat(executed.versions().get(0).executedAt()).isNotNull();
        assertThat(area(demo.east()).openCount()).isEqualTo(2);
        assertThat(area(demo.west()).openCount()).isEqualTo(1);
        assertThat(cases.execute(id, new ExecutionRequest(2, null), demo.supervisor()).impacts()).hasSize(3);

        topology.replaceCoverage(demo.facility(), demo.r2(), List.of(), 1L);
        var active = cases.detail(id);
        assertThat(active.candidates()).anyMatch(candidate -> candidate.circuitId() == demo.r2());
        var amended = cases.plan(id, new PlanRequest(selected(active.candidates()), today.minusHours(1), today.plusDays(9),
                demo.worker(), "延长并保留已确认范围", today.plusDays(9), null), demo.supervisor());
        assertThat(amended.versions().get(0).impacts()).hasSize(3);
    }

    @Test
    void plannedAmendmentCannotReactivateRestoredSourceOrReplaceEffectiveOwnerBeforeExecution() {
        var demo = fixture();
        LocalDateTime at = LocalDateTime.now();
        var initial = cases.planned(new PlannedRequest(demo.facility(), List.of(demo.r1()), "首版停用",
                at.minusMinutes(5), at.plusHours(2), demo.worker(), "首版措施", at.plusHours(2)), demo.supervisor());
        long id = initial.summary().id();
        cases.approve(id, new DecisionRequest(1, true, null), demo.supervisor());
        var first = cases.execute(id, new ExecutionRequest(1, null), demo.supervisor());
        long released = first.impacts().stream().filter(item -> item.areaId() == demo.east()).findFirst().orElseThrow().id();
        cases.work(id, new WorkRequest(List.of(released), "东区复验", true, null, null, null), demo.worker());
        cases.restore(id, new RestoreRequest(List.of(released), null), demo.supervisor());
        var all = topology.candidates(demo.facility(), List.of(demo.r1(), demo.r2())).stream()
                .map(item -> new Selection(item.circuitId(), item.areaId(), item.coverageVersion())).toList();
        assertThatThrownBy(() -> cases.plan(id, new PlanRequest(all, at.minusMinutes(5), at.plusHours(3),
                demo.supervisor(), "重新停用东区", at.plusHours(3), null), demo.supervisor()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("新建停用事项");
        var revised = all.stream().filter(item -> item.circuitId() != demo.r1() || item.areaId() != demo.east()).toList();
        var pending = cases.plan(id, new PlanRequest(revised, at.minusMinutes(5), at.plusHours(3),
                demo.supervisor(), "增加第二回路", at.plusHours(3), null), demo.supervisor());
        assertThat(pending.summary().assigneeId()).isEqualTo(demo.worker());
        assertThat(pending.versions().get(0).assigneeId()).isEqualTo(demo.supervisor());
        cases.approve(id, new DecisionRequest(2, true, null), demo.supervisor());
        var remaining = first.impacts().stream().filter(item -> item.id() != released).map(Impact::id).toList();
        cases.work(id, new WorkRequest(remaining, "西区复验", true, null, null, null), demo.worker());
        cases.restore(id, new RestoreRequest(remaining, null), demo.supervisor());
        assertThatThrownBy(() -> cases.execute(id, new ExecutionRequest(2, null), demo.supervisor()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("新建停用事项");
        assertThatThrownBy(() -> cases.close(id, new NoteRequest(null), demo.supervisor()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("待处理");
        var withdrawn = cases.cancel(id, new NoteRequest("撤销未执行的修订"), demo.supervisor());
        assertThat(withdrawn.versions().get(0).status()).isEqualTo("CANCELLED");
        assertThat(withdrawn.versions().get(0).approvedAt()).isNotNull();
        assertThat(cases.close(id, new NoteRequest(null), demo.supervisor()).summary().status()).isEqualTo("CLOSED");
    }

    @Test
    void archivesOriginalCoverageAndAttachmentBytesAndRejectsExcessAttachments() throws Exception {
        var demo = fixture();
        var reported = report(demo);
        long id = reported.summary().id();
        var verified = cases.verify(id, new VerifyRequest(selected(reported.candidates()), null), demo.supervisor());
        cases.plan(id, new PlanRequest(null, null, null, demo.worker(), "安排值班巡查",
                LocalDateTime.now().plusHours(2), null), demo.supervisor());
        cases.approve(id, new DecisionRequest(1, true, null), demo.supervisor());
        var impacts = verified.impacts().stream().map(Impact::id).toList();
        assertThatThrownBy(() -> cases.archive(id)).isInstanceOf(BusinessException.class).hasMessageContaining("结案");
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "PNG", output);
        var bytes = output.toByteArray();
        String encoded = Base64.getEncoder().encodeToString(bytes);
        assertThatThrownBy(() -> cases.work(id, new WorkRequest(impacts, "路径非法", true, encoded, "../电路.png",
                "image/png"), demo.worker())).isInstanceOf(BusinessException.class).hasMessageContaining("目录");

        for (int number = 1; number <= 12; number++) {
            cases.work(id, new WorkRequest(impacts, "复验已完成", true, encoded, "回路-" + number + ".png", "image/png"), demo.worker());
        }
        assertThatThrownBy(() -> cases.work(id, new WorkRequest(impacts, "附件超量", true, encoded, "额外.png", "image/png"),
                demo.worker())).isInstanceOf(BusinessException.class).hasMessageContaining("12");
        cases.restore(id, new RestoreRequest(impacts, "恢复正常"), demo.supervisor());
        cases.close(id, new NoteRequest("归档"), demo.supervisor());
        String archived = cases.archive(id);
        assertThat(archived).contains("原东区", "回路-12.png", "CASE_CLOSED");
        assertThat(cases.archiveAttachments(id)).hasSize(12).allSatisfy(attachment -> assertThat(attachment.content()).isEqualTo(bytes));
        topology.updateArea(demo.facility(), demo.east(), "NEW-EAST", "改名后东区", "2F");
        topology.replaceCoverage(demo.facility(), demo.r2(), List.of(demo.west()), 1L);
        assertThat(cases.archive(id)).isEqualTo(archived);

        setScope(fixture().location());
        assertThatThrownBy(() -> cases.archive(id)).isInstanceOf(BusinessException.class).hasMessageContaining("无权访问");
        assertThatThrownBy(() -> cases.attachment(id, 1L)).isInstanceOf(BusinessException.class).hasMessageContaining("无权访问");
    }

    @Test
    void waitingApprovalCannotOverwriteEarlierDecision() throws Exception {
        var demo = fixture();
        LocalDateTime at = LocalDateTime.now();
        long id = cases.planned(new PlannedRequest(demo.facility(), List.of(demo.r1()), "等待审批",
                at.minusMinutes(5), at.plusHours(2), demo.worker(), "临时值守", at.plusHours(2)), demo.supervisor())
                .summary().id();
        try (var connection = spring.getBean(DataSource.class).getConnection();
             var sql = connection.createStatement()) {
            connection.setAutoCommit(false);
            int blocker;
            try (var row = sql.executeQuery("SELECT pg_backend_pid() FROM facility_case WHERE id = " + id + " FOR UPDATE")) {
                assertThat(row.next()).isTrue();
                blocker = row.getInt(1);
            }
            var waiting = CompletableFuture.supplyAsync(() ->
                    cases.approve(id, new DecisionRequest(1, false, "重复审批"), demo.worker()));
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            boolean blocked = false;
            do {
                blocked = Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))
                        """, Boolean.class, blocker));
                if (!blocked) {
                    Thread.sleep(20);
                }
            } while (!blocked && System.nanoTime() < deadline);
            assertThat(blocked).isTrue();
            sql.executeUpdate("UPDATE facility_case_plan SET status = 'APPROVED' WHERE case_id = " + id + " AND version = 1");
            connection.commit();
            assertThatThrownBy(() -> waiting.get(5, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(BusinessException.class);
        }
        assertThat(cases.detail(id).summary().approvalStatus()).isEqualTo("APPROVED");
    }

    @Test
    void simulatedEventReplayIsIdempotentAcrossConcurrentRetries() {
        var demo = fixture();
        var request = new FaultRequest(demo.facility(), List.of(demo.r1()), "重放案例", null, "case-001");
        var first = CompletableFuture.supplyAsync(() -> cases.report(request, true, demo.supervisor()));
        var second = CompletableFuture.supplyAsync(() -> cases.report(request, true, demo.supervisor()));
        assertThat(first.join().summary().id()).isEqualTo(second.join().summary().id());
        assertThat(second.join().events()).hasSize(1);
        assertThat(second.join().summary().source()).isEqualTo("SIMULATION");
        assertThatThrownBy(() -> cases.report(new FaultRequest(demo.facility(), List.of(demo.r2()), "另一条回路", null, "case-001"),
                true, demo.supervisor())).isInstanceOf(BusinessException.class).hasMessageContaining("另一组");
    }

    private static Detail report(Fixture demo) {
        return cases.report(new FaultRequest(demo.facility(), List.of(demo.r1(), demo.r2()), "现场上报故障", null, null),
                false, demo.worker());
    }

    private static List<Selection> selected(List<Candidate> candidates) {
        return candidates.stream().map(candidate -> new Selection(candidate.circuitId(), candidate.areaId(),
                candidate.coverageVersion())).toList();
    }

    private static BoardArea area(long id) {
        return cases.board(null, id).get(0);
    }

    private static Fixture fixture() {
        String token = UUID.randomUUID().toString().substring(0, 8);
        long location = jdbc.queryForObject("""
                INSERT INTO placement_location(location_code,name,building,floor) VALUES (?,?,?,'2F') RETURNING id
                """, Long.class, "FACILITY-" + token, "管理点", "楼栋-" + token);
        long system = topology.createSystem(location, "FAS", "火灾自动报警").id();
        long r1 = topology.createCircuit(system, "R1", "第一回路").id();
        long r2 = topology.createCircuit(system, "R2", "第二回路").id();
        long east = topology.createArea(system, "EAST", "原东区", "2F").id();
        long west = topology.createArea(system, "WEST", "原西区", "2F").id();
        topology.replaceCoverage(system, r1, List.of(east, west), 0L);
        topology.replaceCoverage(system, r2, List.of(east), 0L);
        long worker = user("worker-" + token, "现场处置人", "safety_officer");
        long supervisor = user("supervisor-" + token, "安全确认人", "safety_officer");
        accessMigration.initialize();
        return new Fixture(location, system, r1, r2, east, west, worker, supervisor);
    }

    private static long user(String username, String name, String role) {
        return jdbc.queryForObject("""
                INSERT INTO app_user(username,password,real_name,role) VALUES (?,'unused',?,?) RETURNING id
                """, Long.class, username, name, role);
    }

    private static void setScope(Long location) {
        var request = new MockHttpServletRequest();
        request.setAttribute(BusinessDataScope.class.getName(), new BusinessDataScope(true, List.of(location)));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private record Fixture(long location, long facility, long r1, long r2, long east, long west, long worker, long supervisor) {
    }
}
