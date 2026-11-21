package com.firesafety.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.common.Result;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Set;

@Component
public class BusinessAccess implements HandlerInterceptor {
    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD");
    private static final Set<String> CONFIRMED_TOOLS = Set.of(
            "equipment_transfer", "equipment_pending_scrap", "equipment_scrap",
            "purchase_request_create", "purchase_order_convert", "purchase_order_receive");

    private final BusinessSessions sessions;
    private final BusinessAudit audit;
    private final ObjectMapper json;
    private final byte[] mcpKey;

    public BusinessAccess(BusinessSessions sessions, BusinessAudit audit, ObjectMapper json,
                          @Value("${firesafety.mcp-token:}") String mcpToken) {
        this.sessions = sessions;
        this.audit = audit;
        this.json = json;
        this.mcpKey = mcpToken.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if (!(handler instanceof HandlerMethod method) || "OPTIONS".equals(request.getMethod())) {
            return true;
        }
        boolean mcp = trustedMcp(request.getHeader("X-Firesafety-Mcp"));
        boolean read = READ_METHODS.contains(request.getMethod());
        if (mcp && read) {
            return true;
        }
        BusinessActor actor;
        try {
            String cookie = request.getHeader(HttpHeaders.COOKIE);
            actor = cookie == null ? null : sessions.resolve(cookie);
        } catch (RestClientException unavailable) {
            return reject(response, 503, "无法校验登录身份，请稍后重试");
        }
        if (actor == null) {
            return reject(response, 401, "请先登录");
        }
        request.setAttribute(BusinessActor.ATTRIBUTE, actor);
        if (read) {
            return true;
        }
        BusinessWrite permission = method.getMethodAnnotation(BusinessWrite.class);
        if (permission == null || actor.id() == null ||
                (!"admin".equals(actor.role()) && !Arrays.asList(permission.value()).contains(actor.role()))) {
            return reject(response, 403, "当前角色无权执行此操作");
        }
        String tool = mcp ? request.getHeader("X-Firesafety-Agent-Tool") : null;
        if (mcp && (tool == null || tool.isBlank())) {
            return reject(response, 403, "MCP 写操作缺少工具身份");
        }
        boolean approvalRequired = tool != null && CONFIRMED_TOOLS.contains(tool);
        if (approvalRequired && !"1".equals(request.getHeader("X-Firesafety-Approved"))) {
            return reject(response, 403, "Agent 操作必须先经人工确认");
        }
        request.setAttribute(BusinessAudit.ATTRIBUTE, audit.begin(request, actor, tool, approvalRequired));
        return true;
    }

    private boolean trustedMcp(String supplied) {
        return mcpKey.length > 0 && supplied != null && MessageDigest.isEqual(
                mcpKey, supplied.getBytes(StandardCharsets.UTF_8));
    }

    private boolean reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getOutputStream(), Result.error(status, message));
        return false;
    }
}
