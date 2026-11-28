package com.firesafety.service;

import com.firesafety.dto.ComplianceTrendReport.Day;
import com.firesafety.dto.LocationCoverageReport.Coverage;
import com.firesafety.dto.LocationCoverageReport.Requirement;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {"firesafety.init.enabled=true", "firesafety.init.insert-sample-data=false"})
@Transactional
class ComplianceCoveragePostgresTest {
    @Container
    static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void dataSource(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", DATABASE::getJdbcUrl);
        properties.add("spring.datasource.username", DATABASE::getUsername);
        properties.add("spring.datasource.password", DATABASE::getPassword);
    }

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private LocationCoverageService coverage;
    @Autowired
    private ComplianceTrendService trends;

    @Test
    void capturesDueAndOnTimeInspectionsAndExcludesHeldEquipmentFromThePoint() {
        LocalDate today = LocalDate.now();
        long point = jdbc.queryForObject("""
                INSERT INTO placement_location (location_code, name) VALUES ('COVERAGE-A', '一楼东侧') RETURNING id
                """, Long.class);
        long empty = jdbc.queryForObject("""
                INSERT INTO placement_location (location_code, name) VALUES ('COVERAGE-B', '二楼东侧') RETURNING id
                """, Long.class);
        long model = jdbc.queryForObject("""
                INSERT INTO equipment_model (model_code, name, category) VALUES ('C-A', '测试器材', '灭火器') RETURNING id
                """, Long.class);
        long available = addItem("C-01", point, model, today, false);
        long held = addItem("C-02", point, model, today, true);
        long inStock = jdbc.queryForObject("""
                INSERT INTO equipment_item (equipment_no, model_id, status, location_id, expire_at)
                VALUES ('C-03', ?, 20, ?, ?) RETURNING id
                """, Long.class, model, point, today.plusYears(1));

        long completed = jdbc.queryForObject("""
                INSERT INTO todo (item_id, location_at_creation, todo_type, due_date, status, handled_at)
                VALUES (?, ?, 'INSPECTION', ?, 1, ?) RETURNING id
                """, Long.class, available, point, today, today.atTime(10, 0));
        jdbc.update("""
                INSERT INTO inspection_record (item_id, inspected_at, result, todo_id) VALUES (?, ?, 1, ?)
                """, available, today.atTime(10, 0), completed);
        jdbc.update("INSERT INTO todo (item_id, todo_type, due_date) VALUES (?, 'INSPECTION', ?)", held, today);
        jdbc.update("""
                INSERT INTO todo (item_id, todo_type, due_date, status, handled_at)
                VALUES (?, 'INSPECTION', ?, 1, ?)
                """, inStock, today, today.minusDays(1).atTime(10, 0));
        long finding = jdbc.queryForObject("""
                INSERT INTO inspection_record (item_id, inspected_at, result) VALUES (?, ?, 2) RETURNING id
                """, Long.class, held, today.minusDays(2).atTime(10, 0));
        jdbc.update("""
                INSERT INTO inspection_remediation (item_id, inspection_id, location_id, status, due_date, opened_at)
                VALUES (?, ?, ?, 'REPORTED', ?, ?)
                """, held, finding, point, today.minusDays(1), today.minusDays(2).atTime(10, 0));

        var requirement = new Requirement("FIRE_EXTINGUISHER", 3);
        coverage.replaceRequirements(point, List.of(requirement));
        coverage.replaceRequirements(empty, List.of(requirement));
        var rows = coverage.report(List.of(point, empty)).locations();
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).requirements()).containsExactly(new Coverage("FIRE_EXTINGUISHER", 3, 1, 2));
        assertThat(rows.get(1).requirements()).containsExactly(new Coverage("FIRE_EXTINGUISHER", 3, 0, 3));

        assertThat(trends.history(7, List.of(point)).days()).isEmpty();
        jdbc.update("UPDATE equipment_item SET location_id = ? WHERE id = ?", empty, available);
        trends.captureToday();
        trends.captureToday();
        assertThat(trends.history(7, List.of(point)).days()).containsExactly(new Day(today, 1, 2, 1, 1, 3));
        assertThat(trends.history(7, List.of(empty)).days()).containsExactly(new Day(today, 1, 0, 0, 0, 2));
    }

    private long addItem(String number, long point, long model, LocalDate today, boolean held) {
        return jdbc.queryForObject("""
                INSERT INTO equipment_item (equipment_no, model_id, status, location_id, expire_at, inspection_hold)
                VALUES (?, ?, 30, ?, ?, ?) RETURNING id
                """, Long.class, number, model, point, today.plusYears(1), held);
    }
}
