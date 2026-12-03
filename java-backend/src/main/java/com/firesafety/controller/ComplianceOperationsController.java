package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;

import com.firesafety.auth.BusinessDataScope;
import com.firesafety.auth.BusinessWrite;
import com.firesafety.common.Result;
import com.firesafety.dto.ComplianceTrendReport;
import com.firesafety.dto.LocationCoverageReport;
import com.firesafety.dto.LocationCoverageReport.Requirement;
import com.firesafety.service.ComplianceTrendService;
import com.firesafety.service.LocationCoverageService;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/compliance")
public class ComplianceOperationsController {
    private final LocationCoverageService coverage;
    private final ComplianceTrendService trends;

    public ComplianceOperationsController(LocationCoverageService coverage, ComplianceTrendService trends) {
        this.coverage = coverage;
        this.trends = trends;
    }

    @Operation(summary = "按类别统计点位应配、可用台数和缺口")
    @BusinessPermission("dashboard.view")
    @GetMapping("/coverage")
    public Result<LocationCoverageReport> coverage(@RequestParam(required = false) Long locationId) {
        return Result.success(coverage.report(locationIds(locationId)));
    }

    @Operation(summary = "配置点位器材应配台数")
    @BusinessPermission("masterdata.manage")
    @PutMapping("/coverage/{locationId}")
    @BusinessWrite
    public Result<Void> replace(@PathVariable Long locationId, @RequestBody List<Requirement> requirements) {
        BusinessDataScope.current().requireLocation(locationId);
        coverage.replaceRequirements(locationId, requirements);
        return Result.success(null);
    }

    @Operation(summary = "查询合规历史快照")
    @BusinessPermission("dashboard.view")
    @GetMapping("/trends")
    public Result<ComplianceTrendReport> trends(@RequestParam(required = false) Long locationId,
                                                @RequestParam(defaultValue = "30") int days) {
        return Result.success(trends.history(days, locationIds(locationId)));
    }

    private List<Long> locationIds(Long selected) {
        BusinessDataScope scope = BusinessDataScope.current();
        if (selected != null) {
            scope.requireLocation(selected);
            return List.of(selected);
        }
        return scope.restricted() ? scope.locationIds() : null;
    }
}
