package com.firesafety.auth;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.List;

/** The point IDs visible to the actor for the lifetime of the business request. */
public record BusinessDataScope(boolean restricted, List<Long> locationIds) {
    static final String ATTRIBUTE = BusinessDataScope.class.getName();
    static final BusinessDataScope UNRESTRICTED = new BusinessDataScope(false, List.of());

    public BusinessDataScope {
        locationIds = List.copyOf(locationIds);
    }

    public static BusinessDataScope current() {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        Object value = request == null ? null : request.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        return value instanceof BusinessDataScope scope ? scope : UNRESTRICTED;
    }

    public boolean allowsLocation(Long locationId) {
        return !restricted || (locationId != null && locationIds.contains(locationId));
    }

    public void requireLocation(Long locationId) {
        if (!allowsLocation(locationId)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "当前账号无权访问此点位的业务数据");
        }
    }

    public <T> void filter(LambdaQueryWrapper<T> query, SFunction<T, Long> locationColumn) {
        if (!restricted) {
            return;
        }
        if (locationIds.isEmpty()) {
            query.apply("1 = 0");
        } else {
            query.in(locationColumn, locationIds);
        }
    }
}
