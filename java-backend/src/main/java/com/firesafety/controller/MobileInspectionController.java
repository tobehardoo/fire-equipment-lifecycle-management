package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;

import com.firesafety.auth.BusinessAdminRead;
import com.firesafety.auth.BusinessMemberRead;
import com.firesafety.auth.BusinessWrite;
import com.firesafety.common.Result;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.entity.InspectionRecord;
import com.firesafety.service.EquipmentLabel;
import com.firesafety.service.MobileInspectionService;
import org.springframework.http.CacheControl;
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

import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/api/mobile-inspection")
public class MobileInspectionController {
    private final MobileInspectionService service;

    public MobileInspectionController(MobileInspectionService service) {
        this.service = service;
    }

    @BusinessPermission("inspection.view")
    @GetMapping("/lookup")
    @BusinessMemberRead
    public Result<Lookup> lookup(@RequestParam String equipmentNo) {
        var asset = service.lookup(equipmentNo);
        return Result.success(new Lookup(asset, service.checklist(asset.modelId()), service.recent(asset.id())));
    }

    @BusinessPermission("inspection.submit")
    @PostMapping(value = "/decode", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @BusinessWrite("inspector")
    public Result<Lookup> decode(@RequestParam MultipartFile file) throws IOException {
        if (file.isEmpty() || file.getSize() > 8L * 1024 * 1024) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择不超过 8 MB 的二维码照片");
        }
        return lookup(EquipmentLabel.decode(file.getBytes()));
    }

    @BusinessPermission("inspection.view")
    @GetMapping("/label")
    @BusinessMemberRead
    public ResponseEntity<byte[]> label(@RequestParam String equipmentNo) {
        return image(MediaType.IMAGE_PNG, EquipmentLabel.render(service.lookup(equipmentNo).equipmentNo()));
    }

    @BusinessPermission("inspection.view")
    @GetMapping("/photos/{itemId}/{inspectionId}")
    @BusinessMemberRead
    public ResponseEntity<byte[]> photo(@PathVariable long itemId, @PathVariable long inspectionId) {
        var photo = service.photo(itemId, inspectionId);
        return photo == null ? ResponseEntity.notFound().build()
                : image(MediaType.parseMediaType(photo.contentType()), photo.content());
    }

    @BusinessPermission("inspection.submit")
    @PostMapping("/submit")
    @BusinessWrite("inspector")
    public Result<InspectionRecord> submit(@RequestBody MobileInspectionService.Submission submission) {
        return Result.success(service.submit(submission));
    }

    @BusinessPermission("masterdata.manage")
    @GetMapping("/checklists/{modelId}")
    @BusinessAdminRead
    public Result<List<String>> checklist(@PathVariable long modelId) {
        return Result.success(service.checklist(modelId));
    }

    @BusinessPermission("masterdata.manage")
    @PutMapping("/checklists/{modelId}")
    @BusinessWrite
    public Result<Void> setChecklist(@PathVariable long modelId, @RequestBody ChecklistSettings settings) {
        service.replaceChecklist(modelId, settings.labels());
        return Result.success();
    }

    private ResponseEntity<byte[]> image(MediaType type, byte[] bytes) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff")
                .contentType(type).body(bytes);
    }

    public record Lookup(MobileInspectionService.Asset asset, List<String> checklist,
                         List<MobileInspectionService.SubmissionSummary> recent) {
    }

    public record ChecklistSettings(List<String> labels) {
    }
}
