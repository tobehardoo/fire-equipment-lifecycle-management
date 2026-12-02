import { useMemo, useState } from "react";
import {
  ArrowDownToLine,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  ClipboardCheck,
  FileCheck2,
  LayoutGrid,
  List,
  MapPin,
  Plus,
  ShieldCheck,
  ShoppingCart,
  SlidersHorizontal,
} from "lucide-react";
import { ProButton } from "../components/ui/pro-button";
import {
  EquipmentTable,
  FilterChips,
  MetricStrip,
  PrototypeTitlebar,
  SearchField,
  SectionHeading,
  StageBadge,
} from "../components/Shared";
import { todos, type Stage } from "../data";
import { cn } from "../lib/utils";
import type { VariantProps } from "../variantProps";

const stages: Array<Stage | "all"> = ["all", "待入库", "在库", "在用", "维保中", "待报废", "已报废"];
const stageLabel: Record<Stage | "all", string> = {
  all: "全部阶段",
  待入库: "待入库",
  在库: "在库",
  在用: "在用",
  维保中: "维保中",
  待报废: "待报废",
  已报废: "已报废",
};

export function LedgerVariant(props: VariantProps) {
  const [stage, setStage] = useState<Stage | "all">("all");
  const [density, setDensity] = useState<"comfortable" | "compact">("comfortable");
  const displayedItems = useMemo(
    () => props.items.filter((item) => stage === "all" || item.status === stage),
    [props.items, stage],
  );

  return (
    <div className="ledger-shell">
      <PrototypeTitlebar right={<span className="titlebar-sync"><span /> 数据已同步</span>} />
      <header className="ledger-nav">
        <div className="ledger-brand"><ShieldCheck size={18} /><span>焰守<small>消防器材管理</small></span></div>
        <nav>
          {[
            { label: "器材台账", icon: List },
            { label: "采购申请", icon: ShoppingCart },
            { label: "审批", icon: FileCheck2 },
            { label: "待办", icon: ClipboardCheck },
          ].map((item, index) => {
            const Icon = item.icon;
            return (
              <button key={item.label} type="button" className={cn(index === 0 && "is-active")} onClick={() => props.notify(`${item.label}页面为原型占位`)}>
                <Icon size={14} />{item.label}
              </button>
            );
          })}
        </nav>
        <div className="ledger-nav-user"><span className="avatar-light">周</span><span>周宁<small>安全员</small></span><ChevronDown size={13} /></div>
      </header>

      <main className="ledger-main">
        <SectionHeading
          tone="light"
          eyebrow="EQUIPMENT LEDGER"
          title="器材台账"
          description="每一台器材都能回答：它在哪里、还能不能用、下一次该做什么。"
          actions={
            <>
              <ProButton size="md" backgroundTint="#e5e7eb" className="light-pro-button" onClick={() => props.notify("已生成演示导出文件")}><ArrowDownToLine size={13} /> 导出</ProButton>
              <ProButton size="md" active activeTint="#3b6fd8" onClick={() => props.notify("采购申请表单为原型占位")}><Plus size={13} /> 新建采购申请</ProButton>
            </>
          }
        />
        <MetricStrip tone="light" />

        <section className="ledger-panel">
          <header className="ledger-panel-header">
            <div className="ledger-panel-title"><h2>全部器材</h2><span>{displayedItems.length} / 128</span></div>
            <div className="density-toggle">
              <button type="button" className={cn(density === "comfortable" && "is-active")} onClick={() => setDensity("comfortable")} aria-label="舒适密度"><LayoutGrid size={14} /></button>
              <button type="button" className={cn(density === "compact" && "is-active")} onClick={() => setDensity("compact")} aria-label="紧凑密度"><List size={14} /></button>
            </div>
          </header>
          <div className="ledger-filters">
            <SearchField value={props.query} onChange={props.onQueryChange} tone="light" />
            <label className="light-select"><MapPin size={13} /><select aria-label="点位筛选"><option>全部点位</option><option>研发中心 · A座</option><option>研发中心 · B座</option><option>研发中心 · C座</option></select><ChevronDown size={12} /></label>
            <label className="light-select"><SlidersHorizontal size={13} /><select aria-label="生命周期筛选" value={stage} onChange={(event) => setStage(event.target.value as Stage | "all")}>{stages.map((item) => <option key={item} value={item}>{stageLabel[item]}</option>)}</select><ChevronDown size={12} /></label>
            <FilterChips value={props.risk} onChange={props.onRiskChange} tone="light" />
          </div>
          <div className={cn("ledger-table-body", density === "compact" && "is-compact")}>
            <EquipmentTable
              items={displayedItems}
              selectedId={props.selectedId}
              onSelect={props.onSelect}
              onOpen={props.onOpen}
              tone="light"
            />
          </div>
          <footer className="ledger-pagination">
            <span>显示 {displayedItems.length} 条演示记录 · 全库 128 台</span>
            <div><button type="button" disabled><ChevronLeft size={13} /></button><button type="button" className="is-current">1</button><button type="button" onClick={() => props.notify("演示数据仅一页")}><ChevronRight size={13} /></button><span>每页 10 条</span></div>
          </footer>
        </section>

        <section className="today-todos">
          <header><div><h2>今日待办</h2><span>需要有人在这些时间点处理</span></div><button type="button" onClick={() => props.notify("待办页面为原型占位")}>查看全部 <ChevronRight size={13} /></button></header>
          <div className="today-todo-grid">
            {todos.map((todo) => (
              <button key={todo.id} type="button" onClick={() => props.notify(`已定位 ${todo.equipmentNo}`)}>
                <span className={cn("todo-type", todo.priority === "高" && "is-high")}>{todo.type}</span>
                <strong>{todo.title}</strong>
                <span className="todo-equipment">{todo.equipmentNo}</span>
                <span className="todo-due">{todo.due}<ChevronRight size={12} /></span>
              </button>
            ))}
          </div>
        </section>
      </main>
      <footer className="ledger-statusbar"><span><StageBadge stage="在用" light /> 128 台在用</span><span>数据口径：后端风险判定</span><span>本地演示 · 未连接业务接口</span></footer>
    </div>
  );
}
