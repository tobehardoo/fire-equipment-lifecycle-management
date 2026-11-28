package com.firesafety.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class InspectionRemediation {
    private InspectionRemediation() {
    }

    public enum Status {
        REPORTED, ASSIGNED, REVIEW, RESOLVED, REFERRED_SCRAP
    }

    public enum Disposition {
        ONSITE, MAINTENANCE, SCRAP
    }

    public record Summary(long id, long itemId, String equipmentNo, long inspectionId, Long locationId,
                          String locationName, String anomalyDescription, Long reporterId, String reporterName,
                          Status status, Disposition disposition, Long assigneeId, String assigneeName,
                          LocalDate dueDate, LocalDateTime openedAt, LocalDateTime closedAt) {
    }

    public record Event(long id, String eventType, Long operatorId, String operatorName,
                        LocalDateTime occurredAt, String detail, Long evidenceId) {
    }

    public record Detail(Summary remediation, List<Event> events) {
    }

    public record Assignee(Long id, String name) {
    }

    public record Assignment(Disposition disposition, Long assigneeId, LocalDate dueDate, String note) {
    }

    public record Work(String note, Integer maintenanceType, String vendor, BigDecimal cost, String photoBase64) {
    }

    public record Review(Boolean passed, String note, String photoBase64) {
    }
}
