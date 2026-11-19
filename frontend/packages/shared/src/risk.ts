/**
 * 合规风险五态。等级由后端判定（与 TodoScanScheduler 共用 30/15/7 档位规则），
 * 前端只负责标签与样式映射——不要在这里实现任何日期计算。
 */
export const RISK_LEVELS = ["ok", "soon", "over", "aged", "noloc"] as const;

export type RiskLevel = (typeof RISK_LEVELS)[number];

export const RISK_LABELS: Record<RiskLevel, string> = {
  ok: "正常",
  soon: "临期",
  over: "超期",
  aged: "超龄未报废",
  noloc: "点位缺失",
};

/** 生命周期六态，与 com.firesafety.common.enums.EquipmentStatusEnum 对应。 */
export const LIFECYCLE_STATUS_LABELS: Record<number, string> = {
  10: "待入库",
  20: "在库",
  30: "在用",
  40: "维保中",
  50: "待报废",
  60: "已报废",
};
