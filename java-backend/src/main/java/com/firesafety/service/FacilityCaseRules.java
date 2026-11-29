package com.firesafety.service;

import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Objects;

final class FacilityCaseRules {
    private FacilityCaseRules() {
    }

    static long openImpactCount(Collection<String> statuses) {
        return statuses.stream().filter(status -> !"RESTORED".equals(status)).count();
    }

    static void requireIndependentConfirmation(Long reviewerId, Long testedBy) {
        if (testedBy == null || reviewerId == null || Objects.equals(reviewerId, testedBy)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "恢复必须由提交复验记录以外的安全员确认");
        }
    }

    static void requireExecution(int requestedVersion, int latestVersion, String approvalStatus,
                                 LocalDateTime start, LocalDateTime end, LocalDateTime at) {
        if (requestedVersion != latestVersion || !"APPROVED".equals(approvalStatus)) {
            throw new BusinessException("执行前请确认当前方案版本已获批");
        }
        if (at.isBefore(start) || !at.isBefore(end)) {
            throw new BusinessException("当前时间不在获批的停用时间窗内");
        }
    }
}
