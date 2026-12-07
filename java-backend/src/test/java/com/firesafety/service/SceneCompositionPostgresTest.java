package com.firesafety.service;

import com.firesafety.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers(disabledWithoutDocker = true)
@AutoConfigureMockMvc
@SpringBootTest(properties = {"firesafety.init.enabled=true", "firesafety.init.insert-sample-data=true",
        "firesafety.public-display.sample-enabled=false"})
class SceneCompositionPostgresTest {
    @Container
    static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void dataSource(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", DATABASE::getJdbcUrl);
        properties.add("spring.datasource.username", DATABASE::getUsername);
        properties.add("spring.datasource.password", DATABASE::getPassword);
    }

    @Autowired SceneCompositionService scenes;
    @Autowired SceneModelAssetService assets;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;

    @Test
    void publishesOnlyCompleteBoundSnapshotAndOnlyItsBinary() throws Exception {
        mvc.perform(get("/api/public-display/scene")).andExpect(status().isNotFound());
        mvc.perform(get("/api/public-display/model?publicationId=1")).andExpect(status().isNotFound());
        mvc.perform(get("/api/public-display/metrics")).andExpect(status().isNotFound());
        long admin = jdbc.queryForObject("SELECT id FROM app_user WHERE username='admin'", Long.class);
        byte[] bytes = GlbInspectorTest.triangle(null);
        long assetId = assets.upload("园区", "campus",
                new MockMultipartFile("file", "campus.glb", "model/gltf-binary", bytes), admin).id();
        List<String> buildings = scenes.buildings();
        assertThat(buildings).isNotEmpty();
        var incomplete = scenes.save(0, assetId, List.of(binding(buildings.get(0), 0, 0)), admin);
        if (buildings.size() > 1) {
            assertThatThrownBy(() -> scenes.publish(incomplete.revision(), admin))
                    .isInstanceOf(BusinessException.class).hasMessageContaining("每一栋");
        }
        assertThatThrownBy(() -> scenes.save(0, assetId, List.of(), admin))
                .isInstanceOf(BusinessException.class).hasMessageContaining("刷新");
        assertThatThrownBy(() -> scenes.save(incomplete.revision(), assetId,
                List.of(binding("不存在的楼", null, 1)), admin))
                .isInstanceOf(BusinessException.class).hasMessageContaining("已登记楼栋");

        List<SceneCompositionService.Binding> complete = new ArrayList<>();
        for (int index = 0; index < buildings.size(); index++) {
            complete.add(binding(buildings.get(index), index == 0 ? 0 : null, index * 20));
        }
        long floorAssetId = assets.upload("一层模型", "floor",
                new MockMultipartFile("file", "1f.glb", "model/gltf-binary", bytes), admin).id();
        var locations = scenes.locations();
        assertThat(locations).isNotEmpty();
        var firstLoc = locations.get(0);
        String floorKey = firstLoc.floor().isEmpty() ? "1F" : firstLoc.floor();
        var floorBindings = List.of(new SceneCompositionService.FloorBinding(
                firstLoc.building(), floorKey, floorAssetId, floorKey,
                List.of(new SceneCompositionService.FloorMarker(firstLoc.id(), 1.2, 0, -0.8))));
        var draft = scenes.save(incomplete.revision(), assetId, complete, floorBindings, admin);
        var release = scenes.publish(draft.revision(), admin);
        assertThat(release.bindings()).isEqualTo(complete);
        assertThat(release.floorBindings()).isEqualTo(floorBindings);
        assertThat(scenes.activeModel(release.id())).isEqualTo(bytes);
        assertThat(scenes.activeFloorModel(release.id(), firstLoc.building(), floorKey)).isEqualTo(bytes);
        assets.setEnabled(floorAssetId, false);
        assertThatThrownBy(() -> assets.archive(floorAssetId, admin))
                .isInstanceOf(BusinessException.class).hasMessageContaining("引用");
        assets.setEnabled(floorAssetId, true);
        mvc.perform(get("/api/public-display/scene"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.source").value("published"))
                .andExpect(jsonPath("$.data.version").value("release-" + release.id()))
                .andExpect(jsonPath("$.data.model.sceneType").value("campus"))
                .andExpect(jsonPath("$.data.model.assetId").doesNotExist())
                .andExpect(jsonPath("$.data.floors[0].floor").value(floorKey))
                .andExpect(jsonPath("$.data.floors[0].markers[0].locationCode").doesNotExist());
        mvc.perform(get("/api/public-display/model?publicationId=" + release.id())).andExpect(status().isOk());
        mvc.perform(get("/api/public-display/floor-model")
                .param("publicationId", String.valueOf(release.id()))
                .param("building", firstLoc.building())
                .param("floor", floorKey)).andExpect(status().isOk());
        mvc.perform(get("/api/public-display/floor-model")
                .param("publicationId", String.valueOf(release.id() + 1))
                .param("building", firstLoc.building())
                .param("floor", floorKey)).andExpect(status().isNotFound());
        mvc.perform(get("/api/public-display/model?publicationId=" + (release.id() + 1)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/public-display/metrics")).andExpect(status().isOk());
        mvc.perform(get("/api/scene-models/" + assetId + "/file")).andExpect(status().isUnauthorized());

        var changed = scenes.save(draft.revision(), assetId, List.of(), admin);
        assertThat(changed.revision()).isGreaterThan(draft.revision());
        assertThat(scenes.active().bindings()).isEqualTo(complete);
        assertThatThrownBy(() -> scenes.publish(changed.revision(), admin))
                .isInstanceOf(BusinessException.class).hasMessageContaining("每一栋");
        assets.setEnabled(assetId, false);
        assertThat(scenes.activeModel(release.id())).isEqualTo(bytes);
        assertThatThrownBy(() -> scenes.publish(changed.revision(), admin))
                .isInstanceOf(BusinessException.class).hasMessageContaining("停用");

        long templateId = assets.upload("单栋模板", "building",
                new MockMultipartFile("file", "building.glb", "model/gltf-binary", bytes), admin).id();
        List<SceneCompositionService.Binding> instances = new ArrayList<>();
        for (int index = 0; index < buildings.size(); index++) {
            instances.add(new SceneCompositionService.Binding(buildings.get(index), null,
                    index * 24, 0, 0, 45, 1.5));
        }
        var templateDraft = scenes.save(changed.revision(), templateId, instances, admin);
        var templateRelease = scenes.publish(templateDraft.revision(), admin);
        assertThat(templateRelease.sceneType()).isEqualTo("building");
        assertThat(scenes.activeModel(templateRelease.id())).isEqualTo(bytes);
        assertThatThrownBy(() -> scenes.activeModel(release.id()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("已更新");
        mvc.perform(get("/api/public-display/scene"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.model.sceneType").value("building"));
        jdbc.update("INSERT INTO placement_location(location_code,name,building) "
                + "VALUES ('POST-PUBLISH-LOCATION','新增点位','新楼栋')");
        mvc.perform(get("/api/public-display/metrics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.campus.buildingCount").value(buildings.size()))
                .andExpect(jsonPath("$.data.buildings.length()").value(buildings.size()));
    }

    private static SceneCompositionService.Binding binding(String building, Integer node, double x) {
        return new SceneCompositionService.Binding(building, node, x, 0, 0, 0, 1);
    }
}
