package com.firesafety.auth;

import java.util.List;
import java.util.Set;

/** Registered actions and the legacy roles receiving each action during first migration. */
public final class BusinessPermissionCatalog {
    public static final List<Definition> DEFINITIONS = List.of(
            business("equipment.view", "查看器材与点位"),
            business("equipment.dispose", "执行器材处置", "safety_officer"),
            business("equipment.scrap", "报批及报废器材", "safety_officer"),
            business("inspection.view", "查看巡检记录"),
            business("inspection.submit", "提交巡检", "inspector"),
            business("remediation.view", "查看整改"),
            business("remediation.assign", "分派整改", "safety_officer"),
            business("remediation.work", "提交整改", "safety_officer", "inspector"),
            business("remediation.review", "复核整改", "safety_officer"),
            business("todo.view", "查看待办"),
            business("todo.handle", "处理待办", "inspector"),
            business("request.view", "查看采购申请"),
            business("request.create", "创建采购申请", "safety_officer", "inspector", "purchaser"),
            business("request.approve", "审批采购申请", "safety_officer"),
            business("request.convert", "采购申请转单", "purchaser"),
            business("order.view", "查看采购单与入库记录"),
            business("order.receive", "登记入库", "purchaser"),
            business("dashboard.view", "查看合规汇总"),
            business("facility.view", "查看设施与停用事项"),
            business("facility.report", "上报设施故障", "safety_officer", "inspector"),
            business("facility.replay", "重放模拟故障", "safety_officer"),
            business("facility.verify", "核实设施影响", "safety_officer"),
            business("facility.plan", "提交设施停用方案", "safety_officer"),
            business("facility.approve", "审批设施停用方案", "safety_officer"),
            business("facility.execute", "执行或取消停用", "safety_officer"),
            business("facility.work", "提交设施复验", "safety_officer", "inspector"),
            business("facility.restore", "确认设施恢复", "safety_officer"),
            business("facility.close", "归档设施事项", "safety_officer"),
            new Definition("facility.catalog.manage", "管理消防设施档案", false, Set.of()),
            platform("lobby.model.manage", "管理大厅三维模型资产"),
            platform("system.manage", "管理业务人员授权与审计"),
            platform("masterdata.manage", "管理机构基础资料"));

    private BusinessPermissionCatalog() {
    }

    public static boolean contains(String permission) {
        return DEFINITIONS.stream().anyMatch(item -> item.key().equals(permission));
    }

    public static boolean platform(String permission) {
        return DEFINITIONS.stream().anyMatch(item -> item.key().equals(permission) && item.platform());
    }

    private static Definition business(String key, String label, String... roles) {
        return new Definition(key, label, false, roles.length == 0
                ? Set.of("safety_officer", "inspector", "purchaser") : Set.of(roles));
    }

    private static Definition platform(String key, String label) {
        return new Definition(key, label, true, Set.of());
    }

    public record Definition(String key, String label, boolean platform, Set<String> roles) {
    }
}
