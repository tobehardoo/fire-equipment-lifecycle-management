package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;

import com.firesafety.auth.BusinessWrite;
import com.firesafety.auth.BusinessDataScope;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.firesafety.common.PageResult;
import com.firesafety.common.Result;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.entity.PlacementLocation;
import com.firesafety.service.PlacementLocationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 点位管理控制器。
 *
 * <p>不提供删除：在用器材依赖点位归属，删除会让台账失去位置信息。
 */
@Tag(name = "点位管理")
@RestController
@RequestMapping("/api/locations")
@RequiredArgsConstructor
@Validated
public class PlacementLocationController {

    private final PlacementLocationService locationService;

    @Operation(summary = "分页查询点位")
    @BusinessPermission("equipment.view")
    @GetMapping("/page")
    public Result<PageResult<PlacementLocation>> page(
            @Parameter(description = "当前页码") @RequestParam(defaultValue = "1") Long current,
            @Parameter(description = "每页大小") @RequestParam(defaultValue = "10") Long size,
            @Parameter(description = "点位编码或名称关键字") @RequestParam(required = false) String keyword,
            @Parameter(description = "楼栋") @RequestParam(required = false) String building) {
        Page<PlacementLocation> page = new Page<>(current, size);
        return Result.success(PageResult.from(locationService.pageLocations(page, keyword, building)));
    }

    @Operation(summary = "查询全部点位")
    @BusinessPermission("equipment.view")
    @GetMapping("/list")
    public Result<List<PlacementLocation>> list() {
        return Result.success(locationService.listAll());
    }

    @Operation(summary = "获取单个点位")
    @BusinessPermission("equipment.view")
    @GetMapping("/get/{id}")
    public Result<PlacementLocation> getById(@Parameter(description = "点位ID") @PathVariable Long id) {
        BusinessDataScope.current().requireLocation(id);
        PlacementLocation location = locationService.getById(id);
        if (location == null) {
            return Result.error(ResultCode.DATA_NOT_EXISTS);
        }
        return Result.success(location);
    }

    @Operation(summary = "新增点位")
    @BusinessPermission("masterdata.manage")
    @PostMapping("/create")
    @BusinessWrite
    public Result<PlacementLocation> create(@Valid @RequestBody PlacementLocation location) {
        if (!StringUtils.hasText(location.getLocationCode())) {
            return Result.paramError("点位编码不能为空");
        }
        if (locationService.existsLocationCode(location.getLocationCode(), null)) {
            return Result.error(ResultCode.DATA_EXISTS);
        }
        location.setId(null);
        if (!locationService.save(location)) {
            return Result.error();
        }
        return Result.success(location);
    }

    @Operation(summary = "修改点位")
    @BusinessPermission("masterdata.manage")
    @PutMapping("/update/{id}")
    @BusinessWrite
    public Result<PlacementLocation> update(
            @Parameter(description = "点位ID") @PathVariable Long id,
            @Valid @RequestBody PlacementLocation location) {
        BusinessDataScope.current().requireLocation(id);
        if (locationService.getById(id) == null) {
            return Result.error(ResultCode.DATA_NOT_EXISTS);
        }
        if (locationService.existsLocationCode(location.getLocationCode(), id)) {
            return Result.error(ResultCode.DATA_EXISTS);
        }
        location.setId(id);
        if (!locationService.updateById(location)) {
            return Result.error();
        }
        return Result.success(location);
    }
}
