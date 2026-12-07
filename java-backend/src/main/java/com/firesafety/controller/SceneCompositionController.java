package com.firesafety.controller;

import com.firesafety.auth.BusinessActor;
import com.firesafety.auth.BusinessAdminRead;
import com.firesafety.auth.BusinessPermission;
import com.firesafety.auth.BusinessWrite;
import com.firesafety.common.Result;
import com.firesafety.service.SceneCompositionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/scene-composition")
public class SceneCompositionController {
    private final SceneCompositionService scenes;

    public SceneCompositionController(SceneCompositionService scenes) {
        this.scenes = scenes;
    }

    @BusinessPermission("lobby.model.manage")
    @BusinessAdminRead
    @GetMapping("/buildings")
    public Result<List<String>> buildings() {
        return Result.success(scenes.buildings());
    }

    @BusinessPermission("lobby.model.manage")
    @BusinessAdminRead
    @GetMapping("/locations")
    public Result<List<SceneCompositionService.LocationOption>> locations() {
        return Result.success(scenes.locations());
    }

    @BusinessPermission("lobby.model.manage")
    @BusinessAdminRead
    @GetMapping("/draft")
    public Result<SceneCompositionService.Draft> draft() {
        return Result.success(scenes.draft());
    }

    @BusinessPermission("lobby.model.manage")
    @BusinessWrite
    @PutMapping("/draft")
    public Result<SceneCompositionService.Draft> save(@Valid @RequestBody DraftChange change) {
        return Result.success(scenes.save(change.revision(), change.assetId(), change.bindings(),
                change.floorBindings(), BusinessActor.currentId()));
    }

    @BusinessPermission("lobby.model.manage")
    @BusinessWrite
    @PostMapping("/publish")
    public Result<SceneCompositionService.Publication> publish(@Valid @RequestBody PublishChange change) {
        return Result.success(scenes.publish(change.revision(), BusinessActor.currentId()));
    }

    @BusinessPermission("lobby.model.manage")
    @BusinessAdminRead
    @GetMapping("/active")
    public Result<SceneCompositionService.Publication> active() {
        return Result.success(scenes.active());
    }

    public record DraftChange(@NotNull Long revision, Long assetId,
                              @NotNull List<SceneCompositionService.Binding> bindings,
                              List<SceneCompositionService.FloorBinding> floorBindings) {}
    public record PublishChange(@NotNull Long revision) {}
}
