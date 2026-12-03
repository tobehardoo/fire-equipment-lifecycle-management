package com.firesafety.controller;

import com.firesafety.auth.PublicDisplayRead;
import com.firesafety.common.Result;
import com.firesafety.service.PublicDisplayService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/public-display")
public class PublicDisplayController {
    private final PublicDisplayService display;

    public PublicDisplayController(PublicDisplayService display) {
        this.display = display;
    }

    @PublicDisplayRead
    @GetMapping("/scene")
    public Result<PublicDisplayService.Scene> scene(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return Result.success(display.sampleScene());
    }

    @PublicDisplayRead
    @GetMapping("/metrics")
    public Result<PublicDisplayService.Metrics> metrics(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return Result.success(display.metrics());
    }
}
