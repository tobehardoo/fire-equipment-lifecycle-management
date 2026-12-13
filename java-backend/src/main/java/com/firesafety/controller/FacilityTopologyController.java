package com.firesafety.controller;

import com.firesafety.auth.BusinessPermission;

import com.firesafety.auth.BusinessMemberRead;
import com.firesafety.auth.BusinessWrite;
import com.firesafety.common.enums.FacilityCategory;
import com.firesafety.common.Result;
import com.firesafety.service.FacilityTopologyService;
import com.firesafety.service.FacilityTopologyService.Area;
import com.firesafety.service.FacilityTopologyService.Catalog;
import com.firesafety.service.FacilityTopologyService.Circuit;
import com.firesafety.service.FacilityTopologyService.CoverageCandidate;
import com.firesafety.service.FacilityTopologyService.FacilitySystem;
import com.firesafety.service.FacilityTopologyService.SystemDetail;
import com.firesafety.service.SpatialScopeResolver;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/facilities")
public class FacilityTopologyController {
    private final FacilityTopologyService topology;
    private final SpatialScopeResolver spatialScope;

    public FacilityTopologyController(FacilityTopologyService topology, SpatialScopeResolver spatialScope) {
        this.topology = topology;
        this.spatialScope = spatialScope;
    }

    @BusinessPermission("facility.view")
    @GetMapping
    @BusinessMemberRead
    public Result<Catalog> catalog(
            @RequestParam(required = false) Long regionId,
            @RequestParam(required = false) String building,
            @RequestParam(required = false) String floor) {
        var scoped = spatialScope.resolveLocationIds(regionId, building, floor);
        return Result.success(topology.catalog(scoped));
    }

    @BusinessPermission("facility.view")
    @GetMapping("/categories")
    public Result<List<FacilityCategory.Option>> categories() {
        return Result.success(FacilityCategory.options());
    }

    @BusinessPermission("facility.view")
    @GetMapping("/{systemId}")
    @BusinessMemberRead
    public Result<SystemDetail> detail(@PathVariable long systemId) {
        return Result.success(topology.detail(systemId));
    }

    @BusinessPermission("facility.view")
    @GetMapping("/{systemId}/candidates")
    @BusinessMemberRead
    public Result<List<CoverageCandidate>> candidates(@PathVariable long systemId, @RequestParam List<Long> circuitIds) {
        return Result.success(topology.candidates(systemId, circuitIds));
    }

    @BusinessPermission("facility.catalog.manage")
    @PostMapping
    @BusinessWrite
    public Result<FacilitySystem> createSystem(@Valid @RequestBody SystemInput input) {
        return Result.success(topology.createSystem(input.locationId(), input.code(), input.name(),
                input.category() == null ? "other" : input.category()));
    }

    @BusinessPermission("facility.catalog.manage")
    @PutMapping("/{systemId}")
    @BusinessWrite
    public Result<FacilitySystem> updateSystem(@PathVariable long systemId, @RequestBody SystemEditInput input) {
        return Result.success(topology.updateSystem(systemId, input.code(), input.name(), input.category()));
    }

    @BusinessPermission("facility.catalog.manage")
    @PostMapping("/{systemId}/circuits")
    @BusinessWrite
    public Result<Circuit> createCircuit(@PathVariable long systemId, @RequestBody LabelInput input) {
        return Result.success(topology.createCircuit(systemId, input.code(), input.name()));
    }

    @BusinessPermission("facility.catalog.manage")
    @PutMapping("/{systemId}/circuits/{circuitId}")
    @BusinessWrite
    public Result<Circuit> updateCircuit(@PathVariable long systemId, @PathVariable long circuitId,
                                         @RequestBody LabelInput input) {
        return Result.success(topology.updateCircuit(systemId, circuitId, input.code(), input.name()));
    }

    @BusinessPermission("facility.catalog.manage")
    @PostMapping("/{systemId}/areas")
    @BusinessWrite
    public Result<Area> createArea(@PathVariable long systemId, @RequestBody AreaInput input) {
        return Result.success(topology.createArea(systemId, input.code(), input.name(), input.floor()));
    }

    @BusinessPermission("facility.catalog.manage")
    @PutMapping("/{systemId}/areas/{areaId}")
    @BusinessWrite
    public Result<Area> updateArea(@PathVariable long systemId, @PathVariable long areaId, @RequestBody AreaInput input) {
        return Result.success(topology.updateArea(systemId, areaId, input.code(), input.name(), input.floor()));
    }

    @BusinessPermission("facility.catalog.manage")
    @PutMapping("/{systemId}/circuits/{circuitId}/coverage")
    @BusinessWrite
    public Result<Circuit> replaceCoverage(@PathVariable long systemId, @PathVariable long circuitId,
                                           @Valid @RequestBody CoverageInput input) {
        return Result.success(topology.replaceCoverage(systemId, circuitId, input.areaIds(), input.expectedVersion()));
    }

    public record SystemInput(@NotNull @Positive Long locationId, String code, String name, String category) {
    }

    public record SystemEditInput(String code, String name, String category) {
    }

    public record LabelInput(String code, String name) {
    }

    public record AreaInput(String code, String name, String floor) {
    }

    public record CoverageInput(@NotNull List<Long> areaIds, @PositiveOrZero Long expectedVersion) {
    }
}
