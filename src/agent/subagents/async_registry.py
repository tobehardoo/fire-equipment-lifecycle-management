"""集中定义可由 Agent Protocol 托管的异步子 Agent。"""

from __future__ import annotations

from collections.abc import Awaitable, Callable
from dataclasses import dataclass
import logging
from pathlib import Path
from typing import Any

from deepagents import AsyncSubAgent

from agent.connection_settings import AgentConnectionSettings
from agent.tools.chart_tools import create_chart_tools
from agent.tools.mcp_client import load_chart_mcp_tools, load_mcp_tools

logger = logging.getLogger(__name__)


AsyncToolLoader = Callable[[AgentConnectionSettings], Awaitable[list[Any]]]


@dataclass(frozen=True)
class AsyncSubagentRegistration:
    """描述一个可独立启动的异步子 Agent 的固定配置。"""

    name: str
    graph_id: str
    description: str
    config_path: Path
    tool_loader: AsyncToolLoader
    launch_instruction: str


async def _load_compliance_inspector_tools(settings: AgentConnectionSettings) -> list[Any]:
    """加载异步合规巡检、图表与报告所需的只读业务工具。"""
    common_tools, erp_tools = await load_mcp_tools(settings=settings)
    try:
        raw_chart_tools = await load_chart_mcp_tools(settings=settings)
        chart_tools = create_chart_tools(raw_chart_tools)
    except Exception as exc:
        # 图表 MCP（如本地 1122）不可用时降级为纯文本/表格/Markdown 报告，不阻断合规巡检主流程。
        logger.warning("图表 MCP 工具不可用，已降级跳过图表生成 (%s): %s", type(exc).__name__, exc)
        chart_tools = []
    return [*chart_tools, *erp_tools, *common_tools]


ASYNC_SUBAGENTS: dict[str, AsyncSubagentRegistration] = {
    "compliance_inspector": AsyncSubagentRegistration(
        name="compliance_inspector",
        graph_id="compliance_inspector_async",
        description=(
            "异步合规巡检器。负责到期与超期盘点、巡检历史梳理、合规风险分析、"
            "交互式 HTML 图表和沙箱 Markdown 报告。只读，不执行写操作。"
        ),
        config_path=Path(__file__).parent / "configs" / "compliance_inspector.yaml",
        tool_loader=_load_compliance_inspector_tools,
        launch_instruction=(
            "仅在需要生成「今日值班简报」、多维度合规分析报告、交互式图表或明确要求导出/下载 Markdown 报告文件时，"
            "使用 `start_async_task` 启动 `compliance_inspector`（单点超期数量、配备缺口、设施停用、巡检记录等常规只读查询由主 Agent 同步直查，不要启动异步任务）。"
            "不要同步委派；子 Agent 负责查询、分析、图表和报告；默认在对话中直接输出简报正文与 `echarts` 图表（禁止要求写入报告文件），"
            "仅当用户明确要求「导出/下载报告文件」时才要求子 Agent 写入沙箱并返回标准 REPORT_PATH。任务 ID 仅供系统轮询，不得向用户展示。完成后的图表和报告会自动写回当前会话。"
            "任务提交成功后简短告知已开始并结束本轮，由前台显示进度和产物。不要在本轮轮询或重复提交。"
        ),
    ),
}


def get_async_subagent_registration(name: str) -> AsyncSubagentRegistration:
    """按名称返回异步子 Agent 注册信息，未知名称直接失败。"""
    try:
        return ASYNC_SUBAGENTS[name]
    except KeyError as exc:
        raise ValueError(f"未知异步子 Agent: {name}") from exc


def get_async_subagent_specs(protocol_url: str) -> list[AsyncSubAgent]:
    """返回主 Agent 注册远程任务工具所需的最小子 Agent 描述。"""
    return [
        {
            "name": registration.name,
            "description": registration.description,
            "graph_id": registration.graph_id,
            "url": protocol_url,
        }
        for registration in ASYNC_SUBAGENTS.values()
    ]


def get_async_subagent_instructions() -> str:
    """生成主 Agent 需要遵守的异步任务委派与用户可见性规则。"""
    instructions = "\n".join(
        f"- {registration.launch_instruction}"
        for registration in ASYNC_SUBAGENTS.values()
    )
    return f"""
## 异步合规巡检任务

{instructions}
""".strip()
