import { useMemo, useState } from "react";
import {
  Bell,
  Building2,
  Check,
  ChevronDown,
  ClipboardCheck,
  Download,
  FileCheck2,
  LayoutDashboard,
  ListFilter,
  Map,
  Plus,
  Settings2,
  ShieldCheck,
  ShoppingCart,
  Wrench,
} from "lucide-react";
import { ProButton, ProButtonGroup } from "../components/ui/pro-button";
import {
  EquipmentInspector,
  EquipmentTable,
  FilterChips,
  MetricStrip,
  PrototypeTitlebar,
  RiskBadge,
  SearchField,
  SectionHeading,
} from "../components/Shared";
import { equipment, riskMeta, todos, type Risk } from "../data";
import { cn } from "../lib/utils";
import type { VariantProps } from "../variantProps";

const navItems = [
  { label: "工作台", icon: LayoutDashboard },
  { label: "器材台账", icon: ListFilter, count: 128 },
  { label: "待办", icon: ClipboardCheck, count: 7 },
  { label: "采购申请", icon: ShoppingCart, count: 3 },
  { label: "审批", icon: FileCheck2, count: 2 },
  { label: "点位态势", icon: Map },
];

export function WorkbenchVariant(props: VariantProps) {
  const [activeNav, setActiveNav] = useState("工作台");
  const selected = props.items.find((item) => item.id === props.selectedId) ?? props.items[0];
  const priorityItems = useMemo(
    () => [...equipment].sort((a, b) => riskMeta[b.risk].rank - riskMeta[a.risk].rank).slice(0, 4),
    [],
  );

  return (
    <div className="workbench-shell">
      <PrototypeTitlebar right={<span className="titlebar-sync"><span /> 数据已同步</span>} />
      <header className="pro-toolbar">
        <div className="toolbar-nav">
          {navItems.slice(0, 4).map((item) => {
            const Icon = item.icon;
            return (
              <button
                key={item.label}
                type="button"
                className={cn(activeNav === item.label && "is-active")}
                onClick={() => {
                  setActiveNav(item.label);
                  if (item.label !== "工作台") props.notify(`${item.label}页面为原型占位`);
                }}
              >
                <Icon size={14} /> {item.label}
                {item.count && <span>{item.count}</span>}
              </button>
            );
          })}
        </div>
        <div className="toolbar-actions">
          <SearchField value={props.query} onChange={props.onQueryChange} />
          <ProButton size="md" onClick={() => props.notify("已生成演示导出文件")}><Download size={13} /> 导出</ProButton>
          <ProButton size="md" active activeTint="#4f7de0" onClick={() => props.notify("采购申请表单为原型占位")}><Plus size={13} /> 新建申请</ProButton>
        </div>
      </header>
      <div className="pro-scopebar">
        <FilterChips value={props.risk} onChange={props.onRiskChange} />
        <div className="scope-meta">
          <span>全库 128 台</span><i /><span>24 个点位</span><i /><span>更新于 11:38</span>
        </div>
      </div>

      <div className="workbench-grid">
        <aside className="workbench-sidebar">
          <div className="sidebar-section">
            <span className="sidebar-label">管理</span>
            <nav>
              {navItems.map((item) => {
                const Icon = item.icon;
                return (
                  <button
                    key={item.label}
                    type="button"
                    className={cn(activeNav === item.label && "is-active")}
                    onClick={() => {
                      setActiveNav(item.label);
                      if (item.label !== "工作台") props.notify(`${item.label}页面为原型占位`);
                    }}
                  >
                    <Icon size={15} />
                    <span>{item.label}</span>
                    {item.count && <small>{item.count}</small>}
                  </button>
                );
              })}
            </nav>
          </div>
          <div className="sidebar-section sidebar-risk">
            <span className="sidebar-label">风险分布</span>
            {(["over", "soon", "aged", "noloc"] as Risk[]).map((risk) => {
              const count = equipment.filter((item) => item.risk === risk).length;
              return (
                <button key={risk} type="button" onClick={() => props.onRiskChange(risk)}>
                  <span><i style={{ background: riskMeta[risk].color }} />{riskMeta[risk].label}</span>
                  <strong>{count.toString().padStart(2, "0")}</strong>
                </button>
              );
            })}
          </div>
          <div className="sidebar-section sidebar-todos">
            <span className="sidebar-label">今日待办</span>
            {todos.slice(0, 3).map((todo) => (
              <button key={todo.id} type="button" onClick={() => props.notify(`已定位 ${todo.equipmentNo}`)}>
                <span className={cn("todo-priority", todo.priority === "高" && "is-high")} />
                <span><strong>{todo.title}</strong><small>{todo.equipmentNo} · {todo.due}</small></span>
              </button>
            ))}
          </div>
          <div className="sidebar-user">
            <span className="avatar">周</span>
            <span><strong>周宁</strong><small>安全员</small></span>
            <Settings2 size={14} />
          </div>
        </aside>

        <main className="workbench-main">
          <SectionHeading
            eyebrow="COMPLIANCE WORKSPACE"
            title="合规工作台"
            description="先处理最该处理的那台。器材、点位与待办在同一视图闭环。"
            actions={
              <ProButtonGroup>
                <ProButton size="md" active><LayoutDashboard size={13} /> 工作台</ProButton>
                <ProButton size="md" onClick={() => props.notify("已切换到紧凑视图")}>紧凑视图</ProButton>
              </ProButtonGroup>
            }
          />
          <MetricStrip />
          <section className="workbench-table-section">
            <header className="table-section-header">
              <div><h2>风险队列</h2><span>{props.items.length} 条演示记录 · 按风险排序</span></div>
              <div className="table-header-tools">
                <button type="button" onClick={() => props.notify("列设置已保存到本地原型")}><Settings2 size={13} /> 列设置</button>
                <button type="button" onClick={() => props.notify("已应用高级筛选")}><ListFilter size={13} /> 高级筛选</button>
              </div>
            </header>
            <EquipmentTable
              items={props.items}
              selectedId={props.selectedId}
              onSelect={props.onSelect}
              onOpen={props.onOpen}
            />
            <footer className="table-footer">
              <span><Check size={12} /> 已选择 {selected?.equipmentNo ?? "无"}</span>
              <div><button type="button" disabled>上一页</button><span className="page-current">1</span><button type="button" onClick={() => props.notify("演示数据仅一页")}>下一页</button></div>
            </footer>
          </section>
        </main>

        {selected ? (
          <EquipmentInspector
            item={selected}
            onMaintenance={props.onMaintenance}
            onOpenHistory={props.onOpen}
            maintenanceIds={props.maintenanceIds}
          />
        ) : (
          <aside className="inspector inspector-empty"><ShieldCheck size={28} /><strong>未选择器材</strong><span>调整筛选后选择一台器材</span></aside>
        )}
      </div>
      <footer className="pro-statusbar">
        <span><Building2 size={11} /> 研发中心</span>
        <span>128 台器材</span>
        <span>24 个点位</span>
        <span className="status-selection">{selected?.equipmentNo ?? "未选择"}</span>
        <span className="status-right"><span className="sync-dot" /> 本地演示 · 未连接业务接口</span>
      </footer>
    </div>
  );
}
