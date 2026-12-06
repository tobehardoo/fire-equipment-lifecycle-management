package com.firesafety.controller;

import com.firesafety.auth.BusinessActor;
import com.firesafety.auth.BusinessAdminRead;
import com.firesafety.auth.BusinessPermission;
import com.firesafety.auth.BusinessWrite;
import com.firesafety.common.PageResult;
import com.firesafety.common.Result;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.service.SceneModelAssetService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/scene-models")
public class SceneModelAssetController {
    private final SceneModelAssetService assets;

    public SceneModelAssetController(SceneModelAssetService assets) {
        this.assets = assets;
    }

    @BusinessPermission("lobby.model.manage")
    @BusinessAdminRead
    @GetMapping
    public Result<PageResult<SceneModelAssetService.Summary>> list(
            @RequestParam(defaultValue = "1") long current, @RequestParam(defaultValue = "20") long size) {
        return Result.success(assets.list(current, size));
    }

    @BusinessPermission("lobby.model.manage")
    @BusinessAdminRead
    @GetMapping("/usage")
    public Result<SceneModelAssetService.Usage> usage() {
        return Result.success(assets.usage());
    }

    @BusinessPermission("lobby.model.manage")
    @BusinessAdminRead
    @GetMapping("/{id}")
    public Result<SceneModelAssetService.Asset> detail(@PathVariable long id) {
        return Result.success(assets.get(id));
    }

    @BusinessPermission("lobby.model.manage")
    @BusinessAdminRead
    @GetMapping("/{id}/file")
    public ResponseEntity<byte[]> file(@PathVariable long id) {
        byte[] content;
        try {
            content = assets.content(id);
        } catch (BusinessException missing) {
            // Binary endpoints need a real HTTP error; a JSON Result envelope with status 200 is not a GLB.
            if (!ResultCode.NOT_FOUND.getCode().equals(missing.getCode())) throw missing;
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("model/gltf-binary"))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=scene-model-" + id + ".glb")
                .body(content);
    }

    @BusinessPermission("lobby.model.manage")
    @BusinessWrite
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<SceneModelAssetService.Asset> upload(@RequestParam String name,
            @RequestParam String sceneType, @RequestParam MultipartFile file) {
        return Result.success(assets.upload(name, sceneType, file, BusinessActor.currentId()));
    }

    @BusinessPermission("lobby.model.manage")
    @BusinessWrite
    @PutMapping("/{id}/enabled")
    public Result<SceneModelAssetService.Asset> enabled(@PathVariable long id, @Valid @RequestBody EnabledChange change) {
        return Result.success(assets.setEnabled(id, change.enabled()));
    }

    @BusinessPermission("lobby.model.manage")
    @BusinessWrite
    @PostMapping("/{id}/archive")
    public Result<SceneModelAssetService.Asset> archive(@PathVariable long id) {
        return Result.success(assets.archive(id, BusinessActor.currentId()));
    }

    public record EnabledChange(@NotNull Boolean enabled) {}
}
