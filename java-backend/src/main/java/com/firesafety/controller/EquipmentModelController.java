package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;

import com.firesafety.auth.BusinessWrite;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.firesafety.common.PageResult;
import com.firesafety.common.Result;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.entity.EquipmentModel;
import com.firesafety.service.EquipmentModelService;
import com.firesafety.service.SystemManagementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * 器材型号管理控制器。
 *
 * <p>只提供查询与新增/修改，不提供删除：型号承载检验周期，
 * 被引用后删除会让到期计算失去依据。
 */
@Tag(name = "器材型号管理")
@RestController
@RequestMapping("/api/equipment-models")
@RequiredArgsConstructor
@Validated
public class EquipmentModelController {

    private final EquipmentModelService modelService;
    private final SystemManagementService management;

    @Operation(summary = "分页查询器材型号")
    @BusinessPermission(value = "equipment.view", anyOf = {"masterdata.manage"})
    @GetMapping("/page")
    public Result<PageResult<EquipmentModel>> page(
            @Parameter(description = "当前页码") @RequestParam(defaultValue = "1") Long current,
            @Parameter(description = "每页大小") @RequestParam(defaultValue = "10") Long size,
            @Parameter(description = "型号编码或名称关键字") @RequestParam(required = false) String keyword,
            @Parameter(description = "器材类别") @RequestParam(required = false) String category) {
        Page<EquipmentModel> page = new Page<>(current, size);
        return Result.success(PageResult.from(modelService.pageModels(page, keyword, category)));
    }

    @Operation(summary = "按类别查询型号列表")
    @BusinessPermission(value = "equipment.view", anyOf = {"masterdata.manage"})
    @GetMapping("/list")
    public Result<List<EquipmentModel>> list(
            @Parameter(description = "器材类别，缺省返回全部") @RequestParam(required = false) String category) {
        return Result.success(modelService.listByCategory(category));
    }

    @Operation(summary = "获取单个器材型号")
    @BusinessPermission(value = "equipment.view", anyOf = {"masterdata.manage"})
    @GetMapping("/get/{id}")
    public Result<EquipmentModel> getById(@Parameter(description = "型号ID") @PathVariable Long id) {
        EquipmentModel model = modelService.getById(id);
        if (model == null) {
            return Result.error(ResultCode.DATA_NOT_EXISTS);
        }
        return Result.success(model);
    }

    @Operation(summary = "新增器材型号")
    @BusinessPermission("masterdata.manage")
    @PostMapping("/create")
    @BusinessWrite
    public Result<EquipmentModel> create(@Valid @RequestBody EquipmentModel model) {
        String error = modelError(model);
        if (error != null) return Result.paramError(error);
        if (!management.enabledModelCategory(model.getCategory())) {
            return Result.paramError("请选择启用的型号类别");
        }
        if (modelService.existsModelCode(model.getModelCode(), null)) {
            return Result.error(ResultCode.DATA_EXISTS);
        }
        model.setId(null);
        if (!modelService.save(model)) {
            return Result.error();
        }
        return Result.success(model);
    }

    @Operation(summary = "修改器材型号")
    @BusinessPermission("masterdata.manage")
    @PutMapping("/update/{id}")
    @BusinessWrite
    public Result<EquipmentModel> update(
            @Parameter(description = "型号ID") @PathVariable Long id,
            @Valid @RequestBody EquipmentModel model) {
        String error = modelError(model);
        if (error != null) return Result.paramError(error);
        EquipmentModel before = modelService.getById(id);
        if (before == null) {
            return Result.error(ResultCode.DATA_NOT_EXISTS);
        }
        if (!Objects.equals(before.getCategory(), model.getCategory())
                && !management.enabledModelCategory(model.getCategory())) {
            return Result.paramError("请选择启用的型号类别");
        }
        if (modelService.existsModelCode(model.getModelCode(), id)) {
            return Result.error(ResultCode.DATA_EXISTS);
        }
        model.setId(id);
        if (!modelService.updateById(model)) {
            return Result.error();
        }
        return Result.success(model);
    }

    private static String modelError(EquipmentModel model) {
        if (!StringUtils.hasText(model.getModelCode()) || model.getModelCode().length() > 50
                || !StringUtils.hasText(model.getName()) || model.getName().length() > 100
                || !StringUtils.hasText(model.getUnit()) || model.getUnit().length() > 20) {
            return "请填写有效的型号编码、名称和单位";
        }
        if (model.getSpecification() != null && model.getSpecification().length() > 200) {
            return "型号规格过长";
        }
        if (model.getPurchasePrice() == null || model.getPurchasePrice().compareTo(BigDecimal.ZERO) < 0
                || model.getPurchasePrice().compareTo(new BigDecimal("99999999.99")) > 0
                || model.getInspectionCycleDays() == null || model.getInspectionCycleDays() < 0
                || model.getInspectionCycleDays() > 36500
                || model.getMaintenanceCycleDays() != null && (model.getMaintenanceCycleDays() < 1
                    || model.getMaintenanceCycleDays() > 36500)
                || model.getServiceLifeYears() == null || model.getServiceLifeYears() < 1
                || model.getServiceLifeYears() > 100
                || model.getRequiresPressureTest() == null || model.getRequiresPressureTest() < 0
                || model.getRequiresPressureTest() > 1) {
            return "价格、周期、年限或试压配置无效";
        }
        return null;
    }
}
