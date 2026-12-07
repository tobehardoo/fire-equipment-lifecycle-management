package com.firesafety.controller;

import com.firesafety.auth.PublicDisplayRead;
import com.firesafety.common.Result;
import com.firesafety.service.PublicDisplayService;
import com.firesafety.service.SceneCompositionService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/public-display")
public class PublicDisplayController {
    private final PublicDisplayService display;
    private final SceneCompositionService scenes;
    private final boolean sampleEnabled;

    public PublicDisplayController(PublicDisplayService display, SceneCompositionService scenes,
                                   @Value("${firesafety.public-display.sample-enabled:false}") boolean sampleEnabled) {
        this.display = display;
        this.scenes = scenes;
        this.sampleEnabled = sampleEnabled;
    }

    @PublicDisplayRead
    @GetMapping("/scene")
    public Result<PublicDisplayService.Scene> scene(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        SceneCompositionService.Publication published = scenes.active();
        if (published != null) return Result.success(display.publishedScene(published));
        requireSampleEnabled();
        return Result.success(display.sampleScene());
    }

    @PublicDisplayRead
    @GetMapping("/model")
    public ResponseEntity<byte[]> model(@RequestParam long publicationId) {
        return glbResponse(() -> scenes.activeModel(publicationId));
    }

    @PublicDisplayRead
    @GetMapping("/floor-model")
    public ResponseEntity<byte[]> floorModel(@RequestParam long publicationId,
                                             @RequestParam String building,
                                             @RequestParam String floor) {
        return glbResponse(() -> scenes.activeFloorModel(publicationId, building, floor));
    }

    private ResponseEntity<byte[]> glbResponse(java.util.function.Supplier<byte[]> loader) {
        byte[] content;
        try {
            content = loader.get();
        } catch (com.firesafety.common.exception.BusinessException missing) {
            if (!com.firesafety.common.enums.ResultCode.NOT_FOUND.getCode().equals(missing.getCode())) throw missing;
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("model/gltf-binary"))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .body(content);
    }

    @PublicDisplayRead
    @GetMapping("/metrics")
    public Result<PublicDisplayService.Metrics> metrics(HttpServletResponse response) {
        SceneCompositionService.Publication published = scenes.active();
        if (published == null) requireSampleEnabled();
        response.setHeader("Cache-Control", "no-store");
        if (published == null) return Result.success(display.metrics());
        return Result.success(display.metrics(published.bindings().stream()
                .map(SceneCompositionService.Binding::building).collect(java.util.stream.Collectors.toSet())));
    }

    private void requireSampleEnabled() {
        if (!sampleEnabled) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
