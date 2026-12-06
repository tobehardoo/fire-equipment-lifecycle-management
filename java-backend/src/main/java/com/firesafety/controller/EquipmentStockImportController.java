package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;

import com.firesafety.auth.BusinessAdminRead;
import com.firesafety.auth.BusinessWrite;
import com.firesafety.common.Result;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.service.EquipmentStockImport;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

@RestController
@RequestMapping("/api/equipment-import")
public class EquipmentStockImportController {
    private final EquipmentStockImport importer;

    public EquipmentStockImportController(EquipmentStockImport importer) {
        this.importer = importer;
    }

    @BusinessPermission("masterdata.manage")
    @GetMapping("/template")
    @BusinessAdminRead
    public ResponseEntity<byte[]> template() throws IOException {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=equipment-import.xlsx")
                .body(importer.template());
    }

    @BusinessPermission("masterdata.manage")
    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @BusinessWrite
    public Result<EquipmentStockImport.Preview> preview(@RequestParam MultipartFile file) throws IOException {
        return Result.success(importer.preview(read(file)));
    }

    @BusinessPermission("masterdata.manage")
    @PostMapping(value = "/commit", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @BusinessWrite
    public Result<Map<String, Integer>> commit(@RequestParam MultipartFile file) throws IOException {
        return Result.success(Map.of("imported", importer.importValidated(read(file))));
    }

    private byte[] read(MultipartFile file) throws IOException {
        if (file.isEmpty() || file.getSize() > 2L * 1024 * 1024) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择不超过 2 MB 的 .xlsx 文件");
        }
        return file.getBytes();
    }
}
