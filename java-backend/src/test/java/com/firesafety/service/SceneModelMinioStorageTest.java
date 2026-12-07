package com.firesafety.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {"firesafety.init.enabled=true", "firesafety.init.insert-sample-data=true"})
class SceneModelMinioStorageTest {
    @Container
    static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void dataSource(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", DATABASE::getJdbcUrl);
        properties.add("spring.datasource.username", DATABASE::getUsername);
        properties.add("spring.datasource.password", DATABASE::getPassword);
    }

    @MockBean
    ObjectStorageService storage;

    @Autowired
    SceneModelAssetService assets;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void storesReadsAndArchivesInMinioWhileSupportingLegacyDatabaseBlobFallback() {
        when(storage.isEnabled()).thenReturn(true);
        Map<String, byte[]> bucket = new HashMap<>();
        when(storage.putObject(anyString(), any(byte[].class), anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            bucket.put(key, inv.getArgument(1));
            return key;
        });
        when(storage.getObject(anyString())).thenAnswer(inv -> bucket.get(inv.getArgument(0)));

        long adminId = jdbc.queryForObject("SELECT id FROM app_user WHERE username='admin'", Long.class);
        byte[] model = GlbInspectorTest.triangle(null);
        var file = new MockMultipartFile("file", "campus-minio.glb", "model/gltf-binary", model);

        var uploaded = assets.upload("园区MinIO模型", "campus", file, adminId);
        String objectKey = jdbc.queryForObject(
                "SELECT storage_object_key FROM scene_model_asset WHERE id=?", String.class, uploaded.id());
        assertThat(objectKey).startsWith("scene-models/");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM scene_model_blob WHERE asset_id=?", Integer.class, uploaded.id())).isZero();
        assertThat(assets.content(uploaded.id())).isEqualTo(model);

        // Legacy row without storage_object_key falls back to scene_model_blob
        byte[] legacyBytes = "legacy-glb".getBytes(StandardCharsets.UTF_8);
        jdbc.update("UPDATE scene_model_asset SET storage_object_key=NULL WHERE id=?", uploaded.id());
        jdbc.update("INSERT INTO scene_model_blob(asset_id, content) VALUES (?, ?)", uploaded.id(), legacyBytes);
        assertThat(assets.content(uploaded.id())).isEqualTo(legacyBytes);

        // Restore object key and verify archive triggers deleteObject
        jdbc.update("UPDATE scene_model_asset SET storage_object_key=? WHERE id=?", objectKey, uploaded.id());
        assets.setEnabled(uploaded.id(), false);
        assets.archive(uploaded.id(), adminId);
        verify(storage).deleteObject(objectKey);
    }
}
