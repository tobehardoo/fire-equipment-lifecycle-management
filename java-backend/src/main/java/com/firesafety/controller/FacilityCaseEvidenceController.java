package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.auth.BusinessMemberRead;
import com.firesafety.common.Result;
import com.firesafety.service.FacilityCaseService;
import com.firesafety.service.FacilityEvidenceZip;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@RestController
@RequestMapping("/api/facility-cases/{caseId}/evidence")
public class FacilityCaseEvidenceController {
    private final FacilityCaseService cases;
    private final ObjectMapper json;

    public FacilityCaseEvidenceController(FacilityCaseService cases, ObjectMapper json) {
        this.cases = cases;
        this.json = json;
    }

    @BusinessPermission("facility.view")
    @GetMapping
    @BusinessMemberRead
    public Result<JsonNode> manifest(@PathVariable long caseId) throws IOException {
        return Result.success(json.readTree(cases.archive(caseId)));
    }

    @BusinessPermission("facility.view")
    @GetMapping("/export")
    @BusinessMemberRead
    public ResponseEntity<byte[]> export(@PathVariable long caseId) throws IOException {
        byte[] archive = FacilityEvidenceZip.create(cases.archive(caseId), cases.archiveAttachments(caseId));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=facility-case-" + caseId + ".zip")
                .header("X-Content-Type-Options", "nosniff")
                .body(archive);
    }
}
