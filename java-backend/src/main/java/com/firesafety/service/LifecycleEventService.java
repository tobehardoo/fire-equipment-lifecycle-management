package com.firesafety.service;

import com.firesafety.common.enums.EquipmentStatusEnum;
import com.firesafety.common.enums.LifecycleEventTypeEnum;

import java.util.Map;

/**
 * 履历事件写入服务。
 *
 * <p>履历是审计的底座，只允许追加。把它收在一处，是为了保证所有事件都经过
 * 同一套字段填充（发生时间、前后阶段、详情序列化），不会因为某个业务分支
 * 自己拼一条而漏字段。
 */
public interface LifecycleEventService {

    /**
     * 记录一条履历事件。
     *
     * @param itemId    器材ID
     * @param eventType 事件类型
     * @param from      变更前阶段，可为 null
     * @param to        变更后阶段，可为 null
     * @param detail    详情键值，可为空
     */
    void record(Long itemId, LifecycleEventTypeEnum eventType,
                EquipmentStatusEnum from, EquipmentStatusEnum to,
                Map<String, Object> detail);

    Long recordRemediation(Long itemId, long remediationId, LifecycleEventTypeEnum eventType,
                           EquipmentStatusEnum from, EquipmentStatusEnum to, Long operatorId,
                           Map<String, Object> detail);
}
