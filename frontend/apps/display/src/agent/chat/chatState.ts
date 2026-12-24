/**
 * 对话层的纯函数：输入法判定、审批决策载荷、模型旁白过滤。
 *
 * <p>这些逻辑不依赖组件，是重写中最该先用断言钉住的部分——
 * 它们错了，界面不会报错，只会"看起来正常但行为不对"。
 */

/** Enter 仅在非输入法组合且没有修饰键时发送。 */
export function shouldSendOnEnter(event: KeyboardEvent, isComposing = false): boolean {
  return (
    event.key === "Enter" &&
    !event.isComposing &&
    !isComposing &&
    event.keyCode !== 229 &&
    !event.shiftKey &&
    !event.ctrlKey &&
    !event.altKey &&
    !event.metaKey
  );
}

/** HITL 审批载荷：每个 action 一条决策，顺序与请求一致。 */
export function approvalDecisions(
  actions: Array<{ id?: string }> | null | undefined,
  type: "approve" | "reject",
): { decisions: Array<{ type: "approve" | "reject" }> } {
  return { decisions: (actions ?? []).map(() => ({ type })) };
}

/**
 * 识别模型泄露的内部执行旁白。
 *
 * <p>刻意只匹配整句以委派动词开头、且对象明确是子任务的表述，
 * 不用宽松的 \bdelegate\b——"We must delegate this approval to the officer"
 * 是正常的业务句子，不能被当成旁白抹掉。
 */
export function isInternalAgentNarration(content: unknown): boolean {
  if (typeof content !== "string") return false;
  const text = content.trim();
  return /^(?:(?:i|we)['’]?ll\s+(?:re)?launch\b|(?:i|we)['’]?ll\s+(?:start\s+by\s+)?(?:reading|checking)\s+(?:your\s+)?(?:saved\s+)?preferences\b|(?:i|we)['’]?ll\s+(?:delegate|dispatch)\b.*\b(?:sub-?agent|analysis|task)\b|(?:i|we)\s+(?:will\s+)?(?:delegate|dispatch)\b.*\b(?:sub-?agent|analysis|task)\b|(?:我|我会)先(?:查|查看|读取|检查)(?:一下)?(?:你|您)?的?偏好|正在(?:委派|启动).*(?:子\s*agent|分析|任务)|我将委派.*(?:子\s*agent|分析|任务))/i.test(
    text,
  );
}

/** 把框架限额错误与内部前缀改写成人能读的结论。 */
export function userVisibleAssistantContent(content: string): string {
  if (/(?:tool call limit reached|model call limits exceeded)/i.test(content)) {
    return "本次分析未能形成完整结论。请重试或缩小分析范围后再获取报告。";
  }
  // 只清"整行是资源 ID/静态文件路径说明"的行：要求标签后紧跟冒号。
  // 这样"资源 ID 为 FE-001 的器材已报废"这类正常结论不会被整行抹掉。
  return content
    .replace(
      /^\s*(?:[-*]\s*)?(?:资源(?:\s|\*|_)*ID|静态(?:\s|\*|_)*HTML(?:\s|\*|_)*文件)\s*[:：][^\r\n]*(?:\r?\n|$)/gim,
      "",
    )
    .replace(/^\s*(?:主\s*Agent|main\s+agent)\s*[：:,，]?\s*/i, "");
}

const TOOL_LABELS: Record<string, [string, string, string]> = {
  equipment_search: ["正在查询器材台账", "已查询器材台账", "查询器材台账失败"],
  equipment_availability: ["正在核对可用台数", "已核对可用台数", "核对可用台数失败"],
  equipment_enable: ["正在启用器材", "已启用器材", "启用器材失败"],
  equipment_transfer: ["正在调拨器材", "已调拨器材", "调拨器材失败"],
  equipment_scrap: ["正在提交报废", "已提交报废", "提交报废失败"],
  risk_report: ["正在分析合规风险", "已完成合规风险分析", "分析合规风险失败"],
  location_coverage: ["正在核对点位配备缺口", "已核对点位配备缺口", "核对点位配备缺口失败"],
  compliance_trends: ["正在读取合规趋势", "已读取合规趋势", "读取合规趋势失败"],
  remediation_overdue_list: ["正在排查超期整改", "已排查超期整改", "排查超期整改失败"],
  facility_outage_board: ["正在核对设施停用状态", "已核对设施停用状态", "核对设施停用状态失败"],
  facility_outage_detail: ["正在查看停用与复验详情", "已查看停用与复验详情", "查看停用详情失败"],
  todo_due_list: ["正在查询到期待办", "已查询到期待办", "查询到期待办失败"],
  todo_overdue_list: ["正在查询超期待办", "已查询超期待办", "查询超期待办失败"],
  todo_count: ["正在统计待办数量", "已统计待办数量", "统计待办数量失败"],
  inspection_history: ["正在梳理巡检履历", "已梳理巡检履历", "梳理巡检履历失败"],
  inspection_submit: ["正在提交巡检记录", "已提交巡检记录", "提交巡检记录失败"],
  purchase_request_query: ["正在查询采购申请", "已查询采购申请", "查询采购申请失败"],
  purchase_request_create: ["正在提交采购申请", "已提交采购申请", "提交采购申请失败"],
  purchase_order_convert: ["正在生成采购单", "已生成采购单", "生成采购单失败"],
  purchase_order_receive: ["正在办理采购入库", "已办理采购入库", "采购入库失败"],
  model_query: ["正在查询器材型号", "已查询器材型号", "查询器材型号失败"],
  spatial_tree: ["正在读取空间层级", "已读取空间层级", "读取空间层级失败"],
  regulation_search: ["正在检索消防法规", "已检索消防法规", "检索消防法规失败"],
  web_search: ["正在检索参考资料", "已检索参考资料", "检索参考资料失败"],
  get_chart_spec: ["正在准备图表配置", "已准备图表配置", "准备图表配置失败"],
  generate_visualization: ["正在生成可视化图表", "已生成可视化图表", "生成图表失败"],
  start_async_task: ["正在后台生成分析报告", "后台分析报告已生成", "后台任务未完成"],
  task: ["正在委派子任务处理", "子任务已完成", "子任务未完成"],
};

/** 将底层工具名映射为用户可读的活动状态文案，避免直接暴露英文工具名或 JSON。 */
export function describeToolActivity(
  toolName?: string,
  status?: "calling" | "pending" | "done" | "failed",
  subagentName?: string,
): string {
  const key = (toolName ?? "").trim();
  const entry = TOOL_LABELS[key];
  if (entry) {
    if (status === "failed") return entry[2];
    if (status === "done") return entry[1];
    if (key === "start_async_task" && subagentName === "compliance_inspector") {
      return "正在后台生成合规分析简报";
    }
    return entry[0];
  }
  if (status === "failed") return "处理步骤未完成";
  if (status === "done") return "已完成数据核查";
  return "正在处理业务数据";
}
