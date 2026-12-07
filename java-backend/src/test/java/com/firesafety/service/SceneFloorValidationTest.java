package com.firesafety.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SceneFloorValidationTest {
    @Test
    void validatesFloorAssetTypeAndLocationBoundaries() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        SceneModelAssetService assets = mock(SceneModelAssetService.class);
        GlbInspector inspector = mock(GlbInspector.class);
        SceneCompositionService service = new SceneCompositionService(jdbc, new ObjectMapper(), assets, inspector);

        when(jdbc.queryForList(anyString(), org.mockito.ArgumentMatchers.<Class<String>>any()))
                .thenReturn(List.of("1号楼"));
        when(jdbc.query(anyString(), org.mockito.ArgumentMatchers.<RowMapper<SceneCompositionService.LocationOption>>any()))
                .thenReturn(List.of(
                        new SceneCompositionService.LocationOption(11L, "A-1F-01", "东门消火栓", "1号楼", "1F", "东区"),
                        new SceneCompositionService.LocationOption(12L, "A-2F-01", "二层配电间", "1号楼", "2F", "配电间")
                ));
        when(assets.get(100L)).thenReturn(new SceneModelAssetService.Asset(
                100L, "一层模型", "floor", "1f.glb", 1024, "a".repeat(64), List.of(), 1, true,
                1L, LocalDateTime.now(), LocalDateTime.now(), null, null));
        when(assets.get(101L)).thenReturn(new SceneModelAssetService.Asset(
                101L, "园区模型", "campus", "campus.glb", 1024, "b".repeat(64), List.of(), 1, true,
                1L, LocalDateTime.now(), LocalDateTime.now(), null, null));

        var buildingBindings = List.of(new SceneCompositionService.Binding("1号楼", null, 0, 0, 0, 0, 1));
        var validFloors = List.of(
                new SceneCompositionService.FloorBinding("1号楼", "1F", 100L, "一层",
                        List.of(new SceneCompositionService.FloorMarker(11L, 1.5, 0, -2.0))),
                new SceneCompositionService.FloorBinding("1号楼", "2F", null, "二层",
                        List.of(new SceneCompositionService.FloorMarker(12L, -1.0, 0, 3.0)))
        );
        service.validateFloorBindings(validFloors, buildingBindings);

        assertThatThrownBy(() -> service.validateFloorBindings(
                List.of(new SceneCompositionService.FloorBinding("1号楼", "1F", 101L, "一层", List.of())),
                buildingBindings))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("floor");

        assertThatThrownBy(() -> service.validateFloorBindings(
                List.of(new SceneCompositionService.FloorBinding("1号楼", "1F", 100L, "一层",
                        List.of(new SceneCompositionService.FloorMarker(12L, 0, 0, 0)))),
                buildingBindings))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("点位楼层");
    }

    @Test
    void publishedSceneProjectsFloorWithoutExposingAssetId() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        doNothing().when(jdbc).query(anyString(), any(RowCallbackHandler.class));
        PublicDisplayService service = new PublicDisplayService(jdbc);

        var publication = new SceneCompositionService.Publication(
                9L, 50L, "campus",
                List.of(new SceneCompositionService.Binding("1号楼", null, 0, 0, 0, 0, 1)),
                List.of(new SceneCompositionService.FloorBinding(
                        "1号楼", "1F", 100L, "一层",
                        List.of(new SceneCompositionService.FloorMarker(11L, 2.0, 0.5, -1.0)))),
                1L, LocalDateTime.now());

        PublicDisplayService.Scene scene = service.publishedScene(publication);
        assertThat(scene.floors()).hasSize(1);
        PublicDisplayService.SceneFloor floor = scene.floors().get(0);
        assertThat(floor.building()).isEqualTo("1号楼");
        assertThat(floor.floor()).isEqualTo("1F");
        assertThat(floor.modelUrl()).contains("/api/public-display/floor-model?publicationId=9");
        assertThat(floor.modelUrl()).doesNotContain("100");
        assertThat(floor.markers()).hasSize(1);
        assertThat(floor.markers().get(0).locationId()).isEqualTo(11L);
    }
}
