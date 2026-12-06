package com.firesafety.service;

import com.firesafety.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {"firesafety.init.enabled=true", "firesafety.init.insert-sample-data=true"})
class SceneModelAssetPostgresTest {
    @Container
    static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void dataSource(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", DATABASE::getJdbcUrl);
        properties.add("spring.datasource.username", DATABASE::getUsername);
        properties.add("spring.datasource.password", DATABASE::getPassword);
    }

    @Autowired SceneModelAssetService assets;
    @Autowired JdbcTemplate jdbc;

    @Test
    void persistsPrivateBinarySeparatelyFromMetadataAndConsumesEnabledSceneType() {
        byte[] model = GlbInspectorTest.triangle(null);
        long adminId = jdbc.queryForObject("SELECT id FROM app_user WHERE username='admin'", Long.class);
        var file = new MockMultipartFile("file", "campus.glb", "model/gltf-binary", model);
        var uploaded = assets.upload("园区模型", "campus", file, adminId);
        assertThat(uploaded.sceneType()).isEqualTo("campus");
        assertThat(uploaded.nodes()).hasSize(1);
        assertThat(assets.content(uploaded.id())).isEqualTo(model);
        assertThat(assets.list(1, 20).getRecords()).extracting(SceneModelAssetService.Summary::id)
                .contains(uploaded.id());
        assertThat(assets.list(1, 20).getRecords().get(0).nodeCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT octet_length(content) FROM scene_model_blob WHERE asset_id=?",
                Integer.class, uploaded.id())).isEqualTo(model.length);
        assertThat(assets.setEnabled(uploaded.id(), false).enabled()).isFalse();
        jdbc.update("UPDATE system_dict_item SET enabled=false WHERE type_key='scene_type' AND item_key='campus'");
        assertThatThrownBy(() -> assets.upload("第二个", "campus", file, adminId))
                .isInstanceOf(BusinessException.class).hasMessageContaining("已启用的场景类型");
    }
}
