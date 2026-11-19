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

/** 过滤模型泄露的内部执行旁白，保留面向业务的最终结果。 */
export function isInternalAgentNarration(content: unknown): boolean {
  if (typeof content !== "string") return false;
  return /(?:\b(?:delegate|delegating|sub-?agent|preferences?\s+file)\b|\b(?:i|we)['’]?ll\s+(?:(?:re)?launch|start|dispatch|run)\b.*\b(?:analysis|task)\b|我将委派|正在委派|读取.*(?:偏好|记忆).*(?:文件|后))/i.test(
    content,
  );
}

/** 把框架限额错误与内部前缀改写成人能读的结论。 */
export function userVisibleAssistantContent(content: string): string {
  if (/(?:tool call limit reached|model call limits exceeded)/i.test(content)) {
    return "本次分析未能形成完整结论。请重试或缩小分析范围后再获取报告。";
  }
  return content
    .replace(
      /^[^\r\n]*(?:资源(?:\s|\*|_)*ID|静态(?:\s|\*|_)*HTML(?:\s|\*|_)*文件)[^\r\n]*(?:\r?\n|$)/gim,
      "",
    )
    .replace(/^\s*(?:主\s*Agent|main\s+agent)\s*[：:,，]?\s*/i, "");
}
