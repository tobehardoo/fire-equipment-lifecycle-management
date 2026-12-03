package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;

import com.firesafety.common.Result;
import com.firesafety.dto.ComplianceRiskReport;
import com.firesafety.service.ComplianceRiskReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "合规看板")
@RestController
@RequestMapping("/api/compliance")
public class ComplianceController {
    private final ComplianceRiskReportService reports;

    public ComplianceController(ComplianceRiskReportService reports) {
        this.reports = reports;
    }

    @Operation(summary = "统计当前台账风险、到期档位及器材明细")
    @BusinessPermission("dashboard.view")
    @GetMapping("/risk-report")
    public Result<ComplianceRiskReport> riskReport(
            @RequestParam(required = false) Long modelId,
            @RequestParam(required = false) Long locationId,
            @RequestParam(required = false) String riskLevel,
            @RequestParam(required = false) Integer dueWindow,
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size) {
        return Result.success(reports.riskReport(modelId, locationId, riskLevel, dueWindow, current, size));
    }
}
