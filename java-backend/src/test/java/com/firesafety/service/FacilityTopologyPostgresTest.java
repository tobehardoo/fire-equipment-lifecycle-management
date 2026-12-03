package com.firesafety.service;

import com.firesafety.auth.BusinessDataScope;
import com.firesafety.common.exception.BusinessException;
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

import javax.sql.DataSource;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FacilityTopologyPostgresTest {
    private static PostgreSQLContainer<?> container;
    private static AnnotationConfigApplicationContext spring;
    private static JdbcTemplate jdbc;
    private static FacilityTopologyService topology;

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class Transactions {
    }

    @BeforeAll
    static void start() {
        String url = System.getenv("FACILITY_TOPOLOGY_TEST_URL");
        String username = System.getenv("FACILITY_TOPOLOGY_TEST_USER");
        String password = System.getenv("FACILITY_TOPOLOGY_TEST_PASSWORD");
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
                new ClassPathResource("db/facility-topology.sql"));
        schema.setSqlScriptEncoding("UTF-8");
        schema.execute(dataSource);
        spring = new AnnotationConfigApplicationContext();
        spring.registerBean(DataSource.class, () -> dataSource);
        spring.registerBean(DataSourceTransactionManager.class, () -> new DataSourceTransactionManager(dataSource));
        spring.registerBean(NamedParameterJdbcTemplate.class, () -> new NamedParameterJdbcTemplate(dataSource));
        spring.register(Transactions.class, FacilityTopologyService.class);
        spring.refresh();
        jdbc = new JdbcTemplate(dataSource);
        topology = spring.getBean(FacilityTopologyService.class);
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
    void storesExplicitFacilityCategoryAndRejectsUnknownCategory() {
        long id = topology.createSystem(point("类别楼"), "FAS", "报警系统", "fire_alarm").id();
        assertThat(topology.detail(id).system().category()).isEqualTo("fire_alarm");
        assertThat(topology.updateSystem(id, "FAS", "报警系统", "fire_hydrant").category())
                .isEqualTo("fire_hydrant");
        assertThatThrownBy(() -> topology.updateSystem(id, "FAS", "报警系统", "unknown"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("设施类别");
        assertThat(topology.detail(id).system().category()).isEqualTo("fire_hydrant");
    }

    @Test
    void keepsSeparateCandidateRowsForOverlappingCoverage() {
        long system = topology.createSystem(point("甲栋"), "FAS", "报警系统").id();
        long r1 = topology.createCircuit(system, "R1", "东侧回路").id();
        long r2 = topology.createCircuit(system, "R2", "西侧回路").id();
        long east = topology.createArea(system, "EAST", "东区", "二层").id();
        long west = topology.createArea(system, "WEST", "西区", "二层").id();
        topology.replaceCoverage(system, r1, List.of(east, west), 0L);
        topology.replaceCoverage(system, r2, List.of(west), 0L);

        var observed = topology.candidates(system, List.of(r1, r2));
        assertThat(observed).extracting(row -> row.circuitCode() + "/" + row.areaCode())
                .containsExactly("R1/EAST", "R1/WEST", "R2/WEST");
        assertThat(observed).allMatch(row -> row.coverageVersion() == 1L);

        assertThat(topology.replaceCoverage(system, r1, List.of(west, east), 1L).coverageVersion()).isEqualTo(1L);
        topology.replaceCoverage(system, r1, List.of(east), 1L);
        assertThat(topology.candidates(system, List.of(r1))).hasSize(1).allMatch(row -> row.coverageVersion() == 2L);
        assertThat(observed).hasSize(3).allMatch(row -> row.coverageVersion() == 1L);
        assertThatThrownBy(() -> topology.replaceCoverage(system, r1, List.of(west), 1L))
                .isInstanceOf(BusinessException.class).hasMessageContaining("覆盖关系已更新");
    }

    @Test
    void enforcesLocationScopeAndRejectsMixedSystemIdsBeforeChangingCoverage() {
        long localPoint = point("甲栋");
        long remotePoint = point("乙栋");
        long local = topology.createSystem(localPoint, "FAS", "甲栋报警系统").id();
        long remote = topology.createSystem(remotePoint, "FAS", "乙栋报警系统").id();
        long localCircuit = topology.createCircuit(local, "R1", "甲栋回路").id();
        long remoteCircuit = topology.createCircuit(remote, "R1", "乙栋回路").id();
        long localArea = topology.createArea(local, "EAST", "甲栋东区", "一层").id();
        long remoteArea = topology.createArea(remote, "EAST", "乙栋东区", "一层").id();
        topology.replaceCoverage(local, localCircuit, List.of(localArea), 0L);
        setScope(localPoint);

        assertThat(topology.catalog().locations()).extracting(FacilityTopologyService.Location::id)
                .containsExactly(localPoint);
        assertThat(topology.catalog().systems()).extracting(FacilityTopologyService.FacilitySystem::id)
                .containsExactly(local);
        assertThatThrownBy(() -> topology.detail(remote)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("无权访问");
        assertThatThrownBy(() -> topology.candidates(local, List.of(localCircuit, remoteCircuit)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("回路");
        assertThatThrownBy(() -> topology.replaceCoverage(local, localCircuit, List.of(remoteArea), 1L))
                .isInstanceOf(BusinessException.class).hasMessageContaining("保护区域");
        assertThat(topology.detail(local).coverage()).hasSize(1)
                .allMatch(row -> row.areaId() == localArea && row.coverageVersion() == 1L);

        setScope();
        assertThat(topology.catalog().systems()).isEmpty();
    }

    private static long point(String building) {
        return jdbc.queryForObject("""
                INSERT INTO placement_location (location_code, name, building)
                VALUES (?, ?, ?) RETURNING id
                """, Long.class, UUID.randomUUID().toString(), building, building);
    }

    private static void setScope(Long... locationIds) {
        var request = new MockHttpServletRequest();
        request.setAttribute(BusinessDataScope.class.getName(), new BusinessDataScope(true, List.of(locationIds)));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
}
