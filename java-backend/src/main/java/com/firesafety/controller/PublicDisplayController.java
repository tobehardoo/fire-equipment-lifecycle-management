package com.firesafety.controller;

import com.firesafety.auth.PublicDisplayRead;
import com.firesafety.common.Result;
import com.firesafety.service.PublicDisplayService;
import com.firesafety.service.SceneCompositionService;
import com.firesafety.service.SceneModelAssetService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.InputStream;
import java.util.concurrent.TimeUnit;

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
    public ResponseEntity<StreamingResponseBody> model(@RequestParam long publicationId) {
        return glbResponse(() -> scenes.activeModelStream(publicationId));
    }

    @PublicDisplayRead
    @GetMapping("/floor-model")
    public ResponseEntity<StreamingResponseBody> floorModel(@RequestParam long publicationId,
                                                          @RequestParam String building,
                                                          @RequestParam String floor) {
        return glbResponse(() -> scenes.activeFloorModelStream(publicationId, building, floor));
    }

    private ResponseEntity<StreamingResponseBody> glbResponse(
            java.util.function.Supplier<SceneModelAssetService.ModelStream> loader) {
        SceneModelAssetService.ModelStream modelStream;
        try {
            modelStream = loader.get();
        } catch (com.firesafety.common.exception.BusinessException missing) {
            if (!com.firesafety.common.enums.ResultCode.NOT_FOUND.getCode().equals(missing.getCode())) throw missing;
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        // 在提交 HTTP 200 与 immutable 缓存头前打开底层流，确保 MinIO 缺失/不可用时快速失败。
        InputStream input = modelStream.opener().get();
        StreamingResponseBody body = output -> {
            try (InputStream stream = input) {
                stream.transferTo(output);
            }
        };
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("model/gltf-binary"))
                // URL carries versioned publicationId, so immutable long-lived caching is safe.
                .cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePublic().immutable())
                .header("X-Content-Type-Options", "nosniff");
        if (modelStream.byteLength() >= 0) {
            builder.contentLength(modelStream.byteLength());
        }
        return builder.body(body);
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
