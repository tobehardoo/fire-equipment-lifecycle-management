package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;

import com.firesafety.dto.LocationCoverageReport;
import com.firesafety.service.LocationCoverageService;
import com.firesafety.service.SpatialScopeResolver;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;

@RestController
public class CoverageExportController {
    private final LocationCoverageService coverage;
    private final SpatialScopeResolver spatialScope;

    public CoverageExportController(LocationCoverageService coverage, SpatialScopeResolver spatialScope) {
        this.coverage = coverage;
        this.spatialScope = spatialScope;
    }

    @BusinessPermission("dashboard.view")
    @GetMapping("/api/compliance/coverage/export")
    public ResponseEntity<byte[]> export(
            @RequestParam(required = false) Long locationId,
            @RequestParam(required = false) Long regionId,
            @RequestParam(required = false) String building,
            @RequestParam(required = false) String floor) throws IOException {
        List<Long> locations = spatialScope.resolveLocationIds(locationId, regionId, building, floor);
        LocationCoverageReport report = coverage.report(locations);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=coverage-" + report.asOf() + ".xlsx")
                .body(workbook(report));
    }

    private byte[] workbook(LocationCoverageReport report) throws IOException {
        var labels = report.categories().stream().collect(Collectors.toMap(LocationCoverageReport.Category::code,
                LocationCoverageReport.Category::label));
        try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("点位配备");
            String[] headers = {"统计日期", "点位编码", "点位", "楼栋", "类别", "应配台数", "可用台数", "缺口台数", "点位缺口持续天数"};
            var header = sheet.createRow(0);
            for (int column = 0; column < headers.length; column++) {
                header.createCell(column).setCellValue(headers[column]);
                sheet.setColumnWidth(column, 20 * 256);
            }
            int rowNumber = 1;
            for (var location : report.locations()) {
                if (location.requirements().isEmpty()) {
                    var row = sheet.createRow(rowNumber++);
                    row.createCell(0).setCellValue(report.asOf().toString());
                    row.createCell(1).setCellValue(location.locationCode());
                    row.createCell(2).setCellValue(location.locationName());
                    row.createCell(3).setCellValue(location.building());
                    row.createCell(4).setCellValue("未配置");
                    continue;
                }
                for (var category : location.requirements()) {
                    var row = sheet.createRow(rowNumber++);
                    row.createCell(0).setCellValue(report.asOf().toString());
                    row.createCell(1).setCellValue(location.locationCode());
                    row.createCell(2).setCellValue(location.locationName());
                    row.createCell(3).setCellValue(location.building());
                    row.createCell(4).setCellValue(labels.getOrDefault(category.category(), category.category()));
                    row.createCell(5).setCellValue(category.requiredCount());
                    row.createCell(6).setCellValue(category.availableCount());
                    row.createCell(7).setCellValue(category.gapCount());
                    row.createCell(8).setCellValue(location.gapDays());
                }
            }
            sheet.createFreezePane(0, 1);
            workbook.write(output);
            return output.toByteArray();
        }
    }
}
