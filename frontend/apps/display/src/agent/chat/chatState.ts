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
  return /^(?:(?:i|we)['’]?ll\s+(?:re)?launch\b|(?:i|we)['’]?ll\s+(?:delegate|dispatch)\b.*\b(?:sub-?agent|analysis|task)\b|(?:i|we)\s+(?:will\s+)?(?:delegate|dispatch)\b.*\b(?:sub-?agent|analysis|task)\b|正在(?:委派|启动).*(?:子\s*agent|分析|任务)|我将委派.*(?:子\s*agent|分析|任务))/i.test(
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
