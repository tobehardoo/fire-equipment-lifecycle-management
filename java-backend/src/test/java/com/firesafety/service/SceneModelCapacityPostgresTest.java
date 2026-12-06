package com.firesafety.service;

import com.firesafety.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {"firesafety.init.enabled=true", "firesafety.init.insert-sample-data=true",
        "firesafety.scene-model.total-byte-limit=1000"})
class SceneModelCapacityPostgresTest {
    @Container
    static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:16-alpine");

    @org.springframework.test.context.DynamicPropertySource
    static void dataSource(org.springframework.test.context.DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", DATABASE::getJdbcUrl);
        properties.add("spring.datasource.username", DATABASE::getUsername);
        properties.add("spring.datasource.password", DATABASE::getPassword);
    }

    @Autowired SceneModelAssetService assets;
    @Autowired SceneCompositionService scenes;
    @Autowired JdbcTemplate jdbc;

    @Test
    void quotaAndArchiveProtectDraftAndPublishedModelButFreeUnusedBinary() {
        long admin = jdbc.queryForObject("SELECT id FROM app_user WHERE username='admin'", Long.class);
        byte[] bytes = GlbInspectorTest.triangle(null);
        assertThat(bytes.length * 2).isLessThan(1000);
        assertThat(bytes.length * 3).isGreaterThan(1000);
        var file = new MockMultipartFile("file", "building.glb", "model/gltf-binary", bytes);
        long first = assets.upload("旧模板", "building", file, admin).id();
        long second = assets.upload("发布模板", "building", file, admin).id();
        assertThat(assets.usage()).isEqualTo(new SceneModelAssetService.Usage(bytes.length * 2L, 1000));
        assertThatThrownBy(() -> assets.upload("超额模板", "building", file, admin))
                .isInstanceOf(BusinessException.class).hasMessageContaining("总容量不足");
        assertThatThrownBy(() -> assets.archive(first, admin))
                .isInstanceOf(BusinessException.class).hasMessageContaining("先停用");

        var draft = scenes.save(0, first, List.of(), admin);
        assets.setEnabled(first, false);
        assertThatThrownBy(() -> assets.archive(first, admin))
                .isInstanceOf(BusinessException.class).hasMessageContaining("草稿或发布版本");

        List<SceneCompositionService.Binding> bindings = new ArrayList<>();
        int index = 0;
        for (String name : scenes.buildings()) {
            bindings.add(new SceneCompositionService.Binding(name, null, index++ * 20, 0, 0, 45, 1.5));
        }
        var ready = scenes.save(draft.revision(), second, bindings, admin);
        var published = scenes.publish(ready.revision(), admin);
        assertThat(published.sceneType()).isEqualTo("building");
        assets.setEnabled(second, false);
        assertThatThrownBy(() -> assets.archive(second, admin))
                .isInstanceOf(BusinessException.class).hasMessageContaining("草稿或发布版本");

        var archived = assets.archive(first, admin);
        assertThat(archived.archivedAt()).isNotNull();
        assertThat(archived.archivedBy()).isEqualTo(admin);
        assertThat(assets.archive(first, admin).archivedAt()).isEqualTo(archived.archivedAt());
        assertThat(assets.usage().usedBytes()).isEqualTo(bytes.length);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM scene_model_blob WHERE asset_id=?", Long.class, first))
                .isZero();
        assertThatThrownBy(() -> assets.content(first)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> assets.setEnabled(first, true))
                .isInstanceOf(BusinessException.class).hasMessageContaining("已归档");
        long replacement = assets.upload("新模板", "building", file, admin).id();
        var nextDraft = scenes.save(ready.revision(), replacement, bindings, admin);
        var nextPublication = scenes.publish(nextDraft.revision(), admin);
        assertThat(nextPublication.id()).isNotEqualTo(published.id());
        assertThatThrownBy(() -> assets.archive(second, admin))
                .isInstanceOf(BusinessException.class).hasMessageContaining("草稿或发布版本");
        assertThat(assets.usage().usedBytes()).isEqualTo(bytes.length * 2L);
        assertThat(scenes.activeModel(nextPublication.id())).isEqualTo(bytes);
    }
}
