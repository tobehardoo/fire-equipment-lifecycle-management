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
import java.util.Set;

@Component
public class BusinessAccess implements HandlerInterceptor {
    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD");
    private static final Set<String> CONFIRMED_TOOLS = Set.of(
            "equipment_enable", "equipment_transfer", "equipment_pending_scrap", "equipment_scrap",
            "inspection_submit", "purchase_request_create", "purchase_order_convert", "purchase_order_receive");

    private final BusinessSessions sessions;
    private final BusinessAudit audit;
    private final BusinessScopeDirectory scopes;
    private final ObjectMapper json;
    private final byte[] mcpKey;

    public BusinessAccess(BusinessSessions sessions, BusinessAudit audit, BusinessScopeDirectory scopes, ObjectMapper json,
                          @Value("${firesafety.mcp-token:}") String mcpToken) {
        this.sessions = sessions;
        this.audit = audit;
        this.scopes = scopes;
        this.json = json;
        this.mcpKey = mcpToken.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if (!(handler instanceof HandlerMethod method) || "OPTIONS".equals(request.getMethod())) {
            return true;
        }
        if (READ_METHODS.contains(request.getMethod()) && method.hasMethodAnnotation(PublicDisplayRead.class)) {
            return true;
        }
        String suppliedMcp = request.getHeader("X-Firesafety-Mcp");
        String suppliedAgentTool = request.getHeader("X-Firesafety-Agent-Tool");
        boolean hasMcpHeaders = (suppliedMcp != null && !suppliedMcp.isBlank())
                || (suppliedAgentTool != null && !suppliedAgentTool.isBlank());
        boolean mcp = trustedMcp(suppliedMcp);
        if (hasMcpHeaders && !mcp) {
            return reject(response, 403, "MCP 工具凭证无效");
        }
        boolean read = READ_METHODS.contains(request.getMethod());
        boolean ownAccess = read && method.hasMethodAnnotation(BusinessSelfRead.class);
        BusinessPermission declared = method.getMethodAnnotation(BusinessPermission.class);
        String action = declared == null ? null : declared.value();
        String cookie = request.getHeader(HttpHeaders.COOKIE);
        String readGrant = mcp && read && !BusinessPermissionCatalog.platform(action)
                ? request.getHeader("X-Firesafety-Read-Grant") : null;
        if (mcp && read && cookie == null && readGrant == null) {
            return reject(response, 403, "当前机构要求已绑定的业务人员身份");
        }
        BusinessActor actor;
        try {
            actor = cookie != null ? sessions.resolve(cookie)
                    : readGrant != null ? sessions.resolveReadGrant(readGrant) : null;
        } catch (RestClientException unavailable) {
            return reject(response, 503, "无法校验登录身份，请稍后重试");
        }
        if (actor == null) {
            return reject(response, 401, "请先登录");
        }
        request.setAttribute(BusinessActor.ATTRIBUTE, actor);
        if (ownAccess) {
            if (actor.id() != null) {
                request.setAttribute(BusinessAuthority.ATTRIBUTE, scopes.authority(actor));
            }
            return true;
        }
        if (actor.id() == null) {
            return reject(response, 403, "当前机构要求已绑定的业务人员身份");
        }
        BusinessAuthority authority = scopes.authority(actor);
        request.setAttribute(BusinessAuthority.ATTRIBUTE, authority);
        String effectiveAction = resolveAllowedAction(declared, authority);
        if (effectiveAction == null) {
            return reject(response, 403, "当前任职未获得此操作权限");
        }
        request.setAttribute(BusinessDataScope.ATTRIBUTE, authority.scope(effectiveAction));
        if (read) {
            return true;
        }
        if (!method.hasMethodAnnotation(BusinessWrite.class)) {
            return reject(response, 403, "当前接口没有声明写入权限");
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

    private static String resolveAllowedAction(BusinessPermission declared, BusinessAuthority authority) {
        if (declared == null) {
            return null;
        }
        String primary = declared.value();
        if (primary != null && BusinessPermissionCatalog.contains(primary) && authority.allows(primary)) {
            return primary;
        }
        for (String alt : declared.anyOf()) {
            if (alt != null && BusinessPermissionCatalog.contains(alt) && authority.allows(alt)) {
                return alt;
            }
        }
        return null;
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
