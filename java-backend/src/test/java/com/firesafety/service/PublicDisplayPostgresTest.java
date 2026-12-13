package com.firesafety.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real PostgreSQL projection and anonymous boundary, isolated from business databases. */
@EnabledIfEnvironmentVariable(named = "PUBLIC_DISPLAY_TEST_URL", matches = ".+")
@SpringBootTest(properties = {"firesafety.init.enabled=true", "firesafety.init.insert-sample-data=false",
        "firesafety.public-display.sample-enabled=true"})
@AutoConfigureMockMvc
@Transactional
class PublicDisplayPostgresTest {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        String url = System.getenv("PUBLIC_DISPLAY_TEST_URL");
        if (url == null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/public_display_qa(?:\\?.*)?")) {
            throw new IllegalArgumentException("Display tests require isolated public_display_qa database");
        }
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> System.getenv("PUBLIC_DISPLAY_TEST_USER"));
        properties.add("spring.datasource.password", () -> System.getenv("PUBLIC_DISPLAY_TEST_PASSWORD"));
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;

    @Test
    void anonymousSceneAndLiveMetricsExposeOnlyBuildingLevelAggregates() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String alpha = "甲楼-" + suffix;
        String beta = "乙楼-" + suffix;
        long a = location("A-" + suffix, alpha);
        long b = location("B-" + suffix, beta);
        long alarm = system(a, "alarm-" + suffix, "fire_alarm");
        system(b, "other-" + suffix, "other");
        long model = jdbc.queryForObject("INSERT INTO equipment_model(model_code,name,category) VALUES (?,'测试型号','灭火器') RETURNING id",
                Long.class, "M-" + suffix);
        long due = item("E-A-" + suffix, model, a, true);
        long done = item("E-B-" + suffix, model, b, false);
        jdbc.update("INSERT INTO inspection_record(item_id,inspected_at,result) VALUES (?,CURRENT_TIMESTAMP,1)", done);

        long reporter = jdbc.queryForObject("INSERT INTO app_user(username,password,real_name) VALUES (?,'test-only','隐藏人员') RETURNING id",
                Long.class, "reporter-" + suffix);
        long circuit = jdbc.queryForObject("INSERT INTO facility_circuit(system_id,code,name) VALUES (?,'C1','隐藏回路') RETURNING id",
                Long.class, alarm);
        long area = jdbc.queryForObject("INSERT INTO facility_area(system_id,code,name) VALUES (?,'AREA','隐藏区域') RETURNING id",
                Long.class, alarm);
        long incident = jdbc.queryForObject("""
                INSERT INTO facility_case(facility_id,scope_location_id,facility_code,facility_name,building,
                    kind,source,status,summary,reported_at,reported_by,reporter_name,circuit_ids,candidates)
                VALUES (?,?,'ALARM','隐藏系统',?,'FAULT','MANUAL','OPEN','隐藏故障描述',CURRENT_TIMESTAMP,?,
                    '隐藏人员','[]'::jsonb,'[]'::jsonb) RETURNING id
                """, Long.class, alarm, a, alpha, reporter);
        jdbc.update("""
                INSERT INTO facility_case_impact(case_id,circuit_id,area_id,circuit_code,circuit_name,area_code,
                    area_name,coverage_version,status,activated_at)
                VALUES (?,?,?,'C1','隐藏回路','AREA','隐藏区域',1,'ACTIVE',CURRENT_TIMESTAMP)
                """, incident, circuit, area);

        var scene = mvc.perform(get("/api/public-display/scene"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.source").value("sample"))
                .andExpect(jsonPath("$.data.buildings.length()").value(2))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(scene).contains(alpha, beta).doesNotContain("A-" + suffix);

        String metrics = mvc.perform(get("/api/public-display/metrics"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.campus.buildingCount").value(2))
                .andExpect(jsonPath("$.data.campus.facilitySystems").value(2))
                .andExpect(jsonPath("$.data.campus.unresolvedAreas").value(1))
                .andExpect(jsonPath("$.data.campus.inspection.completed").value(1))
                .andExpect(jsonPath("$.data.campus.inspection.pending").value(1))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(metrics).contains("fire_alarm", "火灾自动报警", "other", "facilityCategories")
                .doesNotContain("隐藏人员", "隐藏故障描述", "隐藏区域", "E-A-" + suffix,
                        "A-" + suffix, "reporter-");
        mvc.perform(get("/api/facilities")).andExpect(status().isUnauthorized());

        jdbc.update("INSERT INTO inspection_record(item_id,inspected_at,result) VALUES (?,CURRENT_TIMESTAMP,1)", due);
        mvc.perform(get("/api/public-display/metrics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.campus.inspection.completed").value(2))
                .andExpect(jsonPath("$.data.campus.inspection.pending").value(0));
    }

    private long location(String code, String building) {
        return jdbc.queryForObject("INSERT INTO placement_location(location_code,name,building) VALUES (?,'隐藏点位',?) RETURNING id",
                Long.class, code, building);
    }

    private long system(long location, String code, String category) {
        return jdbc.queryForObject("INSERT INTO facility_system(location_id,code,name,category) VALUES (?,?,'隐藏设施',?) RETURNING id",
                Long.class, location, code, category);
    }

    private long item(String number, long model, long location, boolean due) {
        return jdbc.queryForObject("""
                INSERT INTO equipment_item(equipment_no,model_id,status,location_id,expire_at,next_inspection_at)
                VALUES (?,?,30,?,CURRENT_DATE + 100, CURRENT_DATE + ?) RETURNING id
                """, Long.class, number, model, location, due ? -1 : 10);
    }
}
