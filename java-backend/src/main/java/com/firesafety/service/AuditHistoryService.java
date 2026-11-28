package com.firesafety.service;

import com.firesafety.common.PageResult;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;

@Service
public class AuditHistoryService {
    private static final String FROM = """
            FROM audit_log a
            LEFT JOIN app_user actor ON actor.id = a.user_id
            LEFT JOIN app_user approver ON approver.id = a.approved_by
            LEFT JOIN equipment_item i ON i.id = a.item_id
            WHERE 1 = 1
            """;

    private final JdbcTemplate jdbc;

    public AuditHistoryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public PageResult<Entry> page(long current, long size, Long userId, String action, String equipmentNo, String result) {
        if (current < 1 || current > 1_000_000 || size < 1 || size > 100) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "页码或每页数量超出范围");
        }
        var from = new StringBuilder(FROM);
        var args = new ArrayList<>();
        if (userId != null) {
            from.append(" AND a.user_id = ? ");
            args.add(userId);
        }
        if (StringUtils.hasText(action)) {
            from.append(" AND position(lower(?) in lower(a.tool_name)) > 0 ");
            args.add(action.strip());
        }
        if (StringUtils.hasText(equipmentNo)) {
            from.append(" AND i.equipment_no = ? ");
            args.add(equipmentNo.strip());
        }
        if (StringUtils.hasText(result)) {
            from.append(switch (result) {
                case "confirmed" -> " AND a.result_summary = 'ERP 200' ";
                case "failed" -> " AND a.result_summary LIKE 'ERP %' AND a.result_summary <> 'ERP 200' ";
                case "pending" -> " AND (a.result_summary = 'PENDING' OR a.result_summary IS NULL) ";
                default -> throw new BusinessException(ResultCode.PARAM_ERROR, "未知审计结果选项");
            });
        }
        long total = jdbc.queryForObject("SELECT count(*) " + from, Long.class, args.toArray());
        args.add(size);
        args.add((current - 1) * size);
        var rows = jdbc.query("""
                SELECT a.id, a.user_id, coalesce(actor.real_name, actor.username) AS actor_name,
                       a.approved_by, coalesce(approver.real_name, approver.username) AS approver_name,
                       a.created_at, a.approved_at, a.tool_name, a.thread_id, a.message_id, a.tool_call_id,
                       a.item_id, i.equipment_no, a.result_summary
                """ + from + " ORDER BY a.created_at DESC NULLS LAST, a.id DESC LIMIT ? OFFSET ?",
                (row, index) -> new Entry(row.getLong("id"), row.getObject("user_id", Long.class),
                        row.getString("actor_name"), row.getObject("approved_by", Long.class),
                        row.getString("approver_name"), row.getObject("created_at", LocalDateTime.class),
                        row.getObject("approved_at", LocalDateTime.class), row.getString("tool_name"),
                        row.getString("thread_id"), row.getString("message_id"), row.getString("tool_call_id"),
                        row.getObject("item_id", Long.class), row.getString("equipment_no"),
                        row.getString("result_summary")), args.toArray());
        return PageResult.of(current, size, total, rows);
    }

    public record Entry(long id, Long userId, String actorName, Long approvedBy, String approverName,
                        LocalDateTime createdAt, LocalDateTime approvedAt, String action, String threadId, String messageId,
                        String toolCallId, Long itemId, String equipmentNo, String result) {
    }
}
