package com.firesafety.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.util.List;

public final class FacilityCase {
    private FacilityCase() {
    }

    public record Selection(Long circuitId, Long areaId, Long coverageVersion) {
    }

    public record Candidate(long circuitId, String circuitCode, String circuitName, long areaId, String areaCode,
                            String areaName, String floor, long coverageVersion) {
    }

    public record FaultRequest(Long facilityId, List<Long> circuitIds, String summary, LocalDateTime occurredAt,
                               String eventKey) {
    }

    public record PlannedRequest(Long facilityId, List<Long> circuitIds, String summary, LocalDateTime windowStart,
                                 LocalDateTime windowEnd, Long assigneeId, String measures, LocalDateTime dueAt) {
    }

    public record VerifyRequest(List<Selection> impacts, String note) {
    }

    public record PlanRequest(List<Selection> impacts, LocalDateTime windowStart, LocalDateTime windowEnd,
                              Long assigneeId, String measures, LocalDateTime dueAt, String note) {
    }

    public record DecisionRequest(Integer version, Boolean approved, String note) {
    }

    public record ExecutionRequest(Integer version, String note) {
    }

    public record WorkRequest(List<Long> impactIds, String note, Boolean passed, String attachmentBase64,
                              String attachmentName, String contentType) {
    }

    public record RestoreRequest(List<Long> impactIds, String note) {
    }

    public record NoteRequest(String note) {
    }

    public record Summary(long id, String kind, String source, String status, long facilityId, long scopeLocationId,
                          String facilityCode, String facilityName, String building, String summary,
                          LocalDateTime occurredAt, LocalDateTime reportedAt, long reportedBy, String reporterName,
                          LocalDateTime verifiedAt, LocalDateTime actualStartedAt, LocalDateTime closedAt,
                          int latestVersion, String approvalStatus, Long assigneeId, String assigneeName,
                          LocalDateTime dueAt, long openImpactCount) {
    }

    public record Impact(long id, long circuitId, String circuitCode, String circuitName, long areaId, String areaCode,
                         String areaName, String floor, long coverageVersion, String status, LocalDateTime activatedAt,
                         Long testedBy, LocalDateTime testedAt, Long restoredBy, LocalDateTime restoredAt) {
        public Candidate coverage() {
            return new Candidate(circuitId, circuitCode, circuitName, areaId, areaCode, areaName, floor, coverageVersion);
        }
    }

    public record Version(int version, String status, List<Candidate> impacts, LocalDateTime windowStart,
                          LocalDateTime windowEnd, long assigneeId, String assigneeName, String measures,
                          LocalDateTime dueAt, LocalDateTime submittedAt, long submittedBy, LocalDateTime approvedAt,
                          Long approvedBy, String decisionNote, LocalDateTime executedAt) {
    }

    public record Event(long id, String type, long actorId, String actorName, LocalDateTime occurredAt, String note,
                        JsonNode detail) {
    }

    public record Attachment(long id, String name, String mediaType, long size, String digest, long eventId) {
    }

    public record Evidence(LocalDateTime closedAt, long closedBy, String closedByName) {
    }

    public record Detail(Summary summary, List<Candidate> candidates, List<Impact> impacts, List<Version> versions,
                         List<Event> events, Evidence evidence, List<Attachment> attachments,
                         List<String> allowedActions) {
    }

    public record Archive(Summary summary, List<Candidate> candidates, List<Impact> impacts, List<Version> versions,
                          List<Event> events, Evidence evidence, List<Attachment> attachments) {
    }

    public record Assignee(long id, String name, String role) {
    }

    public record BoardSource(long caseId, String summary, String kind, String source, String approvalStatus, Long assigneeId,
                              String assigneeName, LocalDateTime dueAt, long impactId, long circuitId,
                              String circuitCode, String circuitName, String status, LocalDateTime activatedAt,
                              LocalDateTime restoredAt) {
    }

    public record BoardArea(long areaId, String areaCode, String areaName, String building, String floor, String status,
                            long openCount, List<BoardSource> sources) {
    }
}
