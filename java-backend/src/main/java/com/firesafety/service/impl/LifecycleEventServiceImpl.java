package com.firesafety.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.auth.BusinessActor;
import com.firesafety.common.enums.EquipmentStatusEnum;
import com.firesafety.common.enums.LifecycleEventTypeEnum;
import com.firesafety.entity.LifecycleEvent;
import com.firesafety.mapper.LifecycleEventMapper;
import com.firesafety.service.LifecycleEventService;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 履历事件写入实现。
 */
@Service
public class LifecycleEventServiceImpl implements LifecycleEventService {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final LifecycleEventMapper eventMapper;

    public LifecycleEventServiceImpl(LifecycleEventMapper eventMapper) {
        this.eventMapper = eventMapper;
    }

    @Override
    public void record(Long itemId, LifecycleEventTypeEnum eventType,
                       EquipmentStatusEnum from, EquipmentStatusEnum to,
                       Map<String, Object> detail) {
        record(itemId, eventType, from, to, BusinessActor.currentId(), null, null, detail);
    }

    @Override
    public Long recordRemediation(Long itemId, long remediationId, LifecycleEventTypeEnum eventType,
                                  EquipmentStatusEnum from, EquipmentStatusEnum to, Long operatorId,
                                  Map<String, Object> detail) {
        return record(itemId, eventType, from, to, operatorId, "INSPECTION_REMEDIATION", remediationId, detail);
    }

    private Long record(Long itemId, LifecycleEventTypeEnum eventType,
                        EquipmentStatusEnum from, EquipmentStatusEnum to, Long operatorId,
                        String relatedType, Long relatedId, Map<String, Object> detail) {
        LifecycleEvent event = new LifecycleEvent();
        event.setItemId(itemId);
        event.setEventType(eventType.getCode());
        event.setFromStatus(from == null ? null : from.getCode());
        event.setToStatus(to == null ? null : to.getCode());
        event.setOccurredAt(LocalDateTime.now());
        event.setOperatorId(operatorId);
        event.setRelatedType(relatedType);
        event.setRelatedId(relatedId);
        event.setDetail(toJson(detail));
        eventMapper.insert(event);
        return event.getId();
    }

    private String toJson(Map<String, Object> detail) {
        if (detail == null || detail.isEmpty()) {
            return null;
        }
        try {
            return JSON.writeValueAsString(detail);
        } catch (JsonProcessingException e) {
            // 详情只是辅助信息，序列化失败不应阻断业务动作
            return null;
        }
    }
}
