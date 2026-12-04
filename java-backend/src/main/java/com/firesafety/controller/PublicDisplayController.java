package com.firesafety.controller;

import com.firesafety.auth.PublicDisplayRead;
import com.firesafety.common.Result;
import com.firesafety.service.PublicDisplayService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/public-display")
public class PublicDisplayController {
    private final PublicDisplayService display;
    private final boolean sampleEnabled;

    public PublicDisplayController(PublicDisplayService display,
                                   @Value("${firesafety.public-display.sample-enabled:false}") boolean sampleEnabled) {
        this.display = display;
        this.sampleEnabled = sampleEnabled;
    }

    @PublicDisplayRead
    @GetMapping("/scene")
    public Result<PublicDisplayService.Scene> scene(HttpServletResponse response) {
        requireSampleEnabled();
        response.setHeader("Cache-Control", "no-store");
        return Result.success(display.sampleScene());
    }

    @PublicDisplayRead
    @GetMapping("/metrics")
    public Result<PublicDisplayService.Metrics> metrics(HttpServletResponse response) {
        requireSampleEnabled();
        response.setHeader("Cache-Control", "no-store");
        return Result.success(display.metrics());
    }

    private void requireSampleEnabled() {
        if (!sampleEnabled) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
