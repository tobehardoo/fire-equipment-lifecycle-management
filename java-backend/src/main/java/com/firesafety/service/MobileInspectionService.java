package com.firesafety.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.auth.BusinessActor;
import com.firesafety.auth.BusinessAudit;
import com.firesafety.auth.BusinessDataScope;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.InspectionRequest;
import com.firesafety.entity.InspectionRecord;
import com.firesafety.mapper.EquipmentItemMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

@Service
public class MobileInspectionService {
    private static final List<String> DEFAULT_CHECKLIST = List.of("外观与指示");
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final InspectionService inspections;

    public MobileInspectionService(JdbcTemplate jdbc, ObjectMapper json, InspectionService inspections) {
        this.jdbc = jdbc;
        this.json = json;
        this.inspections = inspections;
    }

    public Asset lookup(String number) {
        if (number == null || number.isBlank() || number.length() > 50) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请输入有效的器材编号");
        }
        return asset("i.equipment_no = ?", number.strip());
    }

    private Asset asset(String condition, Object key) {
        return asset(condition, key, false);
    }

    private Asset asset(String condition, Object key, boolean lock) {
        var scope = BusinessDataScope.current();
        String scopeLocation = scope.restricted() ? EquipmentItemMapper.BUSINESS_LOCATION_SQL : "i.location_id";
        var asset = jdbc.query("""
                SELECT i.id, i.equipment_no, i.model_id, m.name AS model_name, i.location_id,
                       l.name AS location_name, i.status, i.inspection_hold, %s AS scope_location_id
                FROM equipment_item i JOIN equipment_model m ON m.id = i.model_id
                LEFT JOIN placement_location l ON l.id = i.location_id AND l.deleted = 0
                WHERE i.deleted = 0 AND
                """.formatted(scopeLocation) + condition + (lock ? " FOR UPDATE OF i" : ""), result -> {
            if (!result.next()) {
                return null;
            }
            scope.requireLocation(result.getObject("scope_location_id", Long.class));
            return new Asset(result.getLong("id"), result.getString("equipment_no"), result.getLong("model_id"),
                    result.getString("model_name"), result.getObject("location_id", Long.class),
                    result.getString("location_name"), result.getInt("status"), result.getBoolean("inspection_hold"));
        }, key);
        if (asset == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "器材不存在，请核对标签编号");
        }
        return asset;
    }

    public List<String> checklist(long modelId) {
        List<String> labels = jdbc.query("""
                SELECT labels FROM equipment_model_inspection_checklist WHERE model_id = ?
                """, result -> result.next() ? List.of((String[]) result.getArray(1).getArray()) : null, modelId);
        return labels == null ? DEFAULT_CHECKLIST : labels;
    }

    public void replaceChecklist(long modelId, List<String> labels) {
        if (labels == null || labels.isEmpty() || labels.size() > 15 || labels.stream()
                .anyMatch(label -> label == null || label.isBlank() || label.length() > 80)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请填写 1 到 15 项检查内容，每项不超过 80 个字符");
        }
        var normalized = labels.stream().map(String::strip).toList();
        if (normalized.stream().distinct().count() != normalized.size()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "检查项不得重复");
        }
        int updated = jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO equipment_model_inspection_checklist(model_id, labels)
                    SELECT id, ? FROM equipment_model WHERE id = ? AND deleted = 0
                    ON CONFLICT (model_id) DO UPDATE SET labels = EXCLUDED.labels
                    """);
            statement.setArray(1, connection.createArrayOf("text", normalized.toArray()));
            statement.setLong(2, modelId);
            return statement;
        });
        if (updated == 0) {
            throw new BusinessException(ResultCode.DATA_NOT_EXISTS, "器材型号不存在");
        }
    }

    @Transactional
    public InspectionRecord submit(Submission submission) {
        if (submission.submissionKey() == null || !submission.submissionKey().matches("[a-zA-Z0-9-]{16,64}")) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "缺少巡检提交编号，请重新打开器材");
        }
        Asset asset = asset("i.id = ?", submission.itemId(), true);
        BusinessAudit.linkEquipment(asset.id());
        Long inspector = BusinessActor.currentId();
        String digest = digest(submission);
        var previous = jdbc.query("""
                SELECT s.inspection_id, s.request_digest, r.id AS remediation_id
                FROM inspection_checklist_submission s
                LEFT JOIN inspection_remediation r ON r.inspection_id = s.inspection_id
                WHERE s.item_id = ? AND s.inspector_id = ? AND s.submission_key = ?
                """, result -> result.next() ? new PastSubmission(result.getLong(1), result.getString(2),
                result.getObject(3, Long.class)) : null, asset.id(), inspector, submission.submissionKey());
        if (previous != null) {
            if (!digest.equals(previous.digest())) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "此提交编号已使用，请重新打开器材再填写");
            }
            InspectionRecord existing = inspections.getById(previous.id());
            existing.setRemediationId(previous.remediationId());
            return existing;
        }
        if (submission.answers() == null || submission.answers().stream().anyMatch(answer -> answer == null
                || answer.label() == null || answer.passed() == null)
                || !checklist(asset.modelId()).equals(submission.answers().stream().map(Answer::label).toList())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "检查项不完整或已更新，请重新打开器材");
        }
        String description = submission.anomalyDescription() == null ? "" : submission.anomalyDescription().strip();
        boolean abnormal = !description.isBlank() || submission.answers().stream().anyMatch(answer -> !answer.passed());
        var normalPhoto = abnormal ? null : InspectionEvidence.decode(submission.photoBase64());
        var request = new InspectionRequest();
        request.setItemId(asset.id());
        request.setInspectorId(inspector);
        request.setResult(abnormal ? InspectionRecord.RESULT_ABNORMAL : InspectionRecord.RESULT_NORMAL);
        request.setAnomalyDesc(description);
        if (abnormal) {
            request.setPhotoBase64(submission.photoBase64());
        }
        InspectionRecord record = inspections.submit(request);
        jdbc.update("""
                INSERT INTO inspection_checklist_submission(inspection_id, answers, photo_content_type, photo,
                   item_id, inspector_id, submission_key, request_digest)
                VALUES (?, CAST(? AS jsonb), ?, ?, ?, ?, ?, ?)
                """, record.getId(), encode(submission.answers()), normalPhoto == null ? null : normalPhoto.contentType(),
                normalPhoto == null ? null : normalPhoto.content(), asset.id(), inspector, submission.submissionKey(), digest);
        return record;
    }

    public List<SubmissionSummary> recent(long itemId) {
        asset("i.id = ?", itemId);
        return jdbc.query("""
                SELECT r.id, r.inspected_at, r.result, s.answers, s.photo IS NOT NULL AS has_photo
                FROM inspection_checklist_submission s JOIN inspection_record r ON r.id = s.inspection_id
                WHERE r.item_id = ? AND r.deleted = 0 ORDER BY r.inspected_at DESC, r.id DESC LIMIT 10
                """, (result, index) -> new SubmissionSummary(result.getLong("id"),
                result.getObject("inspected_at", LocalDateTime.class), result.getInt("result"),
                readAnswers(result.getString("answers")), result.getBoolean("has_photo")), itemId);
    }

    public InspectionEvidence photo(long itemId, long inspectionId) {
        asset("i.id = ?", itemId);
        return jdbc.query("""
                SELECT s.photo_content_type, s.photo FROM inspection_checklist_submission s
                JOIN inspection_record r ON r.id = s.inspection_id
                WHERE r.item_id = ? AND r.id = ? AND s.photo IS NOT NULL AND r.deleted = 0
                """, result -> result.next() ? new InspectionEvidence(result.getString(1), result.getBytes(2)) : null,
                itemId, inspectionId);
    }

    private String encode(List<Answer> answers) {
        try {
            return json.writeValueAsString(answers);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("无法保存巡检检查项", error);
        }
    }

    private String digest(Submission submission) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(submission)));
        } catch (NoSuchAlgorithmException | JsonProcessingException error) {
            throw new IllegalStateException("无法生成巡检提交摘要", error);
        }
    }

    private List<Answer> readAnswers(String value) {
        try {
            return List.of(json.readValue(value, Answer[].class));
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("无法读取巡检检查项", error);
        }
    }

    public record Asset(long id, String equipmentNo, long modelId, String modelName, Long locationId,
                        String locationName, int status, boolean inspectionHold) {
    }

    public record Answer(String label, Boolean passed) {
    }

    public record Submission(long itemId, List<Answer> answers, String anomalyDescription, String photoBase64,
                             String submissionKey) {
    }

    private record PastSubmission(long id, String digest, Long remediationId) {
    }

    public record SubmissionSummary(long id, LocalDateTime inspectedAt, int result, List<Answer> answers, boolean hasPhoto) {
    }
}
