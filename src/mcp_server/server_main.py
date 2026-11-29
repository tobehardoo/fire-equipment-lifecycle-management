from fastmcp import FastMCP
from mcp_server.http_base import mcp_lifespan
from mcp_server.server_config import MCP_HOST, MCP_PORT, MCP_PATH


# 创建 FastMCP 实例，注入生命周期管理器
mcp = FastMCP(
    name="Fire-Safety-ERP-MCP-Server",
    instructions=(
        "消防器材台账系统的业务工具集。"
        "risk_report 提供与合规看板一致的风险统计和器材明细。"
        "remediation_overdue_list、location_coverage、compliance_trends 提供整改、点位配备和历史快照。"
        "facility_outage_board 和 facility_outage_detail 查询设施状态、停用与恢复证据。"
        "regulation_search 提供可核验出处的法规条款摘要。"
        "查询类：equipment_search / equipment_detail / equipment_availability / "
        "model_query / location_query / supplier_query / todo_due_list / todo_overdue_list / "
        "todo_count / inspection_history / purchase_order_query / purchase_order_lines。"
        "动作类：equipment_enable / equipment_transfer / equipment_pending_scrap / "
        "equipment_scrap / inspection_submit / purchase_request_create / "
        "purchase_order_convert / purchase_order_receive。"
    ),
    version="2.0.0",
    lifespan=mcp_lifespan # 关键配置
)

# 导入各个分组的注册函数
from mcp_server.tools.equipment_tools import register_equipment_tools
from mcp_server.tools.compliance_tools import register_compliance_tools
from mcp_server.tools.reference_tools import register_reference_tools
from mcp_server.tools.inspection_tools import register_inspection_tools
from mcp_server.tools.purchase_tools import register_purchase_tools
from mcp_server.tools.todo_tools import register_todo_tools
from mcp_server.tools.regulation_tools import register_regulation_tools


# 注册所有分组
register_equipment_tools(mcp)
register_compliance_tools(mcp)
register_reference_tools(mcp)
register_inspection_tools(mcp)
register_purchase_tools(mcp)
register_todo_tools(mcp)
register_regulation_tools(mcp)


def main():

    # 启动 Streamable HTTP 服务
    mcp.run(
        transport="streamable-http",
        host=MCP_HOST,
        port=MCP_PORT,
        path=MCP_PATH
    )
    # 注意：run() 会阻塞，且 lifespan 会在服务器关闭时自动清理资源


if __name__ == "__main__":
    main()
