package com.firesafety.auth;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

public record BusinessActor(Long id, String role) {
    static final String ATTRIBUTE = BusinessActor.class.getName();

    /** 定时扫描等系统操作没有 HTTP 操作者。 */
    public static Long currentId() {
        BusinessActor actor = current();
        return actor == null ? null : actor.id();
    }

    public static BusinessActor current() {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        if (request == null) {
            return null;
        }
        Object actor = request.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        return actor instanceof BusinessActor businessActor ? businessActor : null;
    }
}
