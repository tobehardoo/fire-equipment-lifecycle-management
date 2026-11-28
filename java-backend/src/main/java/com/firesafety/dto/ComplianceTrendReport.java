package com.firesafety.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDate;
import java.util.List;

public record ComplianceTrendReport(@JsonFormat(shape = JsonFormat.Shape.STRING) LocalDate from,
                                     @JsonFormat(shape = JsonFormat.Shape.STRING) LocalDate through,
                                     List<Day> days) {
    public record Day(@JsonFormat(shape = JsonFormat.Shape.STRING) LocalDate date,
                      long capturedLocations, long inspectionsDue,
                      long inspectionsOnTime, long overdueRemediations, long gapCount) {}
}
