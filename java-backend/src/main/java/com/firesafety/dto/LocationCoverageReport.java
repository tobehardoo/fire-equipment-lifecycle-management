package com.firesafety.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDate;
import java.util.List;

public record LocationCoverageReport(@JsonFormat(shape = JsonFormat.Shape.STRING) LocalDate asOf,
                                     List<Category> categories, List<Location> locations) {
    public record Category(String code, String label) {}

    public record Location(long locationId, String locationCode, String locationName, String building,
                           String floor, String area, String responsibleName, String legacyCategories,
                           long requiredCount, long availableCount, long gapCount, long gapDays,
                           List<Coverage> requirements) {}

    public record Coverage(String category, int requiredCount, long availableCount, long gapCount) {}

    public record Requirement(String category, Integer requiredCount) {}
}
