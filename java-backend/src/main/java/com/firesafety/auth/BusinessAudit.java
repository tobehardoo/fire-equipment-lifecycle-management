package com.firesafety.auth;

import com.firesafety.common.Result;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.regex.Pattern;

@RestControllerAdvice
public class BusinessAudit implements ResponseBodyAdvice<Object> {
    static final String ATTRIBUTE = BusinessAudit.class.getName();
    private static final String ITEM_ATTRIBUTE = ATTRIBUTE + ".itemId";
    private static final Pattern EQUIPMENT_PATH = Pattern.compile("/api/equipment-items/(\\d+)/.*");
    private static final Logger log = LoggerFactory.getLogger(BusinessAudit.class);
    private final JdbcTemplate jdbc;

    public BusinessAudit(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Long begin(HttpServletRequest request, BusinessActor actor, String tool, boolean approvalRequired) {
        boolean agent = tool != null;
        String action = agent ? tool : request.getMethod() + " " + request.getRequestURI();
        return jdbc.queryForObject("""
                INSERT INTO audit_log (user_id, thread_id, agent_name, tool_name, args_json, result_summary,
                                       approval_required, approved_by, approved_at, message_id, tool_call_id, item_id)
                VALUES (?, ?, ?, ?, json_build_object('method', CAST(? AS text), 'path', CAST(? AS text))::text,
                        'PENDING', ?, ?, CASE WHEN ? THEN CURRENT_TIMESTAMP ELSE NULL END, ?, ?, ?)
                RETURNING id
                """, Long.class, actor.id(),
                agent ? limit(request.getHeader("X-Firesafety-Thread"), 100) : null,
                agent ? "equipment_ledger" : null, limit(action, 100),
                request.getMethod(), limit(request.getRequestURI(), 500),
                approvalRequired ? 1 : 0, approvalRequired ? actor.id() : null, approvalRequired,
                agent ? limit(request.getHeader("X-Firesafety-Message"), 100) : null,
                agent ? limit(request.getHeader("X-Firesafety-Tool-Call"), 100) : null,
                equipmentPathId(request.getRequestURI()));
    }

    private static Long equipmentPathId(String path) {
        var match = EQUIPMENT_PATH.matcher(path);
        if (match.matches() && match.group(1).length() <= 18) {
            return Long.valueOf(match.group(1));
        }
        return null;
    }

    public static void linkEquipment(Long itemId) {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        if (request != null && itemId != null) {
            request.setAttribute(ITEM_ATTRIBUTE, itemId, RequestAttributes.SCOPE_REQUEST);
        }
    }

    private static String limit(String value, int length) {
        return value == null || value.length() <= length ? value : value.substring(0, length);
    }

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return Result.class.isAssignableFrom(returnType.getParameterType());
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType selectedContentType,
                                  Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (request instanceof ServletServerHttpRequest servlet && body instanceof Result<?> result
                && servlet.getServletRequest().getAttribute(ATTRIBUTE) instanceof Long auditId) {
            try {
                Object itemId = servlet.getServletRequest().getAttribute(ITEM_ATTRIBUTE);
                jdbc.update("UPDATE audit_log SET result_summary = ?, item_id = COALESCE(?, item_id) WHERE id = ?",
                        "ERP " + result.getCode(), itemId, auditId);
            } catch (DataAccessException failed) {
                // 已执行业务操作时保留 PENDING 记录，响应保持真实结果供调用方核对。
                log.error("更新审计结果失败，auditId={}", auditId, failed);
            }
        }
        return body;
    }
}
