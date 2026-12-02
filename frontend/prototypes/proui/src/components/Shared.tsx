import { useState, type CSSProperties, type ReactNode } from "react";
import {
  ArrowUpRight,
  Check,
  CheckCircle2,
  ChevronRight,
  Clock3,
  History,
  MapPin,
  Search,
  ShieldCheck,
  SlidersHorizontal,
  Wrench,
  X,
} from "lucide-react";
import { ProButton } from "./ui/pro-button";
import { ProTitlebar } from "./ui/pro-titlebar";
import {
  dueText,
  equipment,
  riskMeta,
  stageTone,
  type EquipmentItem,
  type Risk,
} from "../data";
import { cn } from "../lib/utils";

export type Tone = "dark" | "light";

export function RiskBadge({ risk, light = false }: { risk: Risk; light?: boolean }) {
  const meta = riskMeta[risk];
  return (
    <span
      className={cn("risk-badge", light && "risk-badge-light")}
      style={{ "--risk-color": meta.color } as CSSProperties}
    >
      <span className="risk-dot" />
      {meta.label}
    </span>
  );
}

export function StageBadge({ stage, light = false }: { stage: EquipmentItem["status"]; light?: boolean }) {
  return (
    <span
      className={cn("stage-badge", light && "stage-badge-light")}
      style={{ "--stage-color": stageTone[stage] } as CSSProperties}
    >
      {stage}
    </span>
  );
}

export function PrototypeTitlebar({ right }: { right?: ReactNode }) {
  return (
    <ProTitlebar
      title="焰守 · 消防器材全生命周期管理"
      trafficLights={false}
      left={
        <span className="titlebar-brand">
          <ShieldCheck size={14} />
          焰守
        </span>
      }
      right={
        <div className="titlebar-right">
          {right}
          <span className="prototype-tag">PROTOTYPE</span>
          <span className="titlebar-date">2026.11.25</span>
        </div>
      }
    />
  );
}

export function SearchField({
  value,
  onChange,
  tone = "dark",
  placeholder = "搜索编号 / 型号 / 点位",
}: {
  value: string;
  onChange: (value: string) => void;
  tone?: Tone;
  placeholder?: string;
}) {
  return (
    <label className={cn("search-field", `search-field-${tone}`)}>
      <Search size={14} />
      <input value={value} onChange={(event) => onChange(event.target.value)} placeholder={placeholder} />
      <kbd>⌘ K</kbd>
    </label>
  );
}

export function FilterChips({
  value,
  onChange,
  tone = "dark",
}: {
  value: Risk | "all";
  onChange: (risk: Risk | "all") => void;
  tone?: Tone;
}) {
  const options: Array<{ value: Risk | "all"; label: string; count: number }> = [
    { value: "all", label: "全部", count: equipment.length },
    { value: "over", label: "超期", count: equipment.filter((item) => item.risk === "over").length },
    { value: "soon", label: "临期", count: equipment.filter((item) => item.risk === "soon").length },
    { value: "aged", label: "超龄", count: equipment.filter((item) => item.risk === "aged").length },
    { value: "noloc", label: "点位缺失", count: equipment.filter((item) => item.risk === "noloc").length },
  ];
  return (
    <div className={cn("filter-chips", `filter-chips-${tone}`)} aria-label="合规风险筛选">
      {options.map((option) => (
        <button
          key={option.value}
          type="button"
          className={cn(value === option.value && "is-active")}
          onClick={() => onChange(option.value)}
        >
          {option.label}
          <span>{option.count}</span>
        </button>
      ))}
    </div>
  );
}

const metrics = [
  { label: "在用器材", value: "128", detail: "覆盖 24 个点位", tone: "normal" },
  { label: "超期", value: "09", detail: "需优先处置", tone: "danger" },
  { label: "30 天内到期", value: "23", detail: "含临期 8 台", tone: "warning" },
  { label: "维保中", value: "06", detail: "不计入可用", tone: "normal" },
  { label: "待报废", value: "04", detail: "2 台待审批", tone: "muted" },
];

export function MetricStrip({ tone = "dark" }: { tone?: Tone }) {
  return (
    <section className={cn("metric-strip", `metric-strip-${tone}`)} aria-label="合规概览">
      {metrics.map((metric) => (
        <div key={metric.label} className="metric-item">
          <span className="metric-label">{metric.label}</span>
          <strong className={cn("metric-value", `metric-${metric.tone}`)}>{metric.value}</strong>
          <span className="metric-detail">{metric.detail}</span>
        </div>
      ))}
    </section>
  );
}

export function EquipmentTable({
  items,
  selectedId,
  onSelect,
  onOpen,
  tone = "dark",
}: {
  items: EquipmentItem[];
  selectedId: string;
  onSelect: (id: string) => void;
  onOpen: (item: EquipmentItem) => void;
  tone?: Tone;
}) {
  return (
    <div className={cn("equipment-table-wrap", `equipment-table-${tone}`)}>
      <table className="equipment-table">
        <thead>
          <tr>
            <th className="check-cell"><span className="fake-check" /></th>
            <th>器材编号</th>
            <th>器材型号</th>
            <th>点位</th>
            <th>阶段</th>
            <th>下次检验</th>
            <th>剩余</th>
            <th>合规风险</th>
            <th className="action-cell">操作</th>
          </tr>
        </thead>
        <tbody>
          {items.map((item) => (
            <tr
              key={item.id}
              className={cn(selectedId === item.id && "is-selected", `row-${item.risk}`)}
              onClick={() => onSelect(item.id)}
            >
              <td className="check-cell"><span className="fake-check" /></td>
              <td>
                <button type="button" className="equipment-no" onClick={() => onSelect(item.id)}>
                  {item.equipmentNo}
                </button>
                <span className="serial-no">{item.serialNo}</span>
              </td>
              <td>
                <span className="model-name">{item.modelName}</span>
                <span className="model-spec">{item.modelSpec}</span>
              </td>
              <td>
                <span className={cn("location-name", item.risk === "noloc" && "location-missing")}>
                  {item.locationName}
                </span>
              </td>
              <td><StageBadge stage={item.status} light={tone === "light"} /></td>
              <td className="mono">{item.nextInspectionAt ?? "—"}</td>
              <td className={cn("mono due-cell", item.daysToDue != null && item.daysToDue < 0 && "is-over")}>
                {dueText(item)}
              </td>
              <td><RiskBadge risk={item.risk} light={tone === "light"} /></td>
              <td className="action-cell">
                <button
                  type="button"
                  className={cn("row-action", tone === "light" && "row-action-light")}
                  onClick={(event) => {
                    event.stopPropagation();
                    onOpen(item);
                  }}
                >
                  详情 <ChevronRight size={12} />
                </button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      {items.length === 0 && (
        <div className="table-empty">
          <Search size={22} />
          <strong>没有匹配的器材</strong>
          <span>试试清空关键词或切换风险筛选</span>
        </div>
      )}
    </div>
  );
}

export function EquipmentInspector({
  item,
  onMaintenance,
  onOpenHistory,
  maintenanceIds,
  tone = "dark",
}: {
  item: EquipmentItem;
  onMaintenance: (item: EquipmentItem) => void;
  onOpenHistory: (item: EquipmentItem) => void;
  maintenanceIds: string[];
  tone?: Tone;
}) {
  const [tab, setTab] = useState<"summary" | "history">("summary");
  const inMaintenance = maintenanceIds.includes(item.id);

  return (
    <aside className={cn("inspector", `inspector-${tone}`)}>
      <div className="inspector-tabs">
        <button type="button" className={cn(tab === "summary" && "is-active")} onClick={() => setTab("summary")}>摘要</button>
        <button type="button" className={cn(tab === "history" && "is-active")} onClick={() => setTab("history")}>履历</button>
      </div>
      <div className="inspector-heading">
        <span className="inspector-eyebrow">当前选中</span>
        <h2>{item.equipmentNo}</h2>
        <RiskBadge risk={item.risk} light={tone === "light"} />
      </div>

      {tab === "summary" ? (
        <>
          <section className="inspector-section">
            <h3>器材信息</h3>
            <dl className="property-list">
              <div><dt>器材型号</dt><dd>{item.modelName}<small>{item.modelSpec}</small></dd></div>
              <div><dt>生命周期</dt><dd><StageBadge stage={item.status} light={tone === "light"} /></dd></div>
              <div><dt>生产厂商</dt><dd>{item.manufacturer}</dd></div>
              <div><dt>序列号</dt><dd className="mono">{item.serialNo}</dd></div>
            </dl>
          </section>
          <section className="inspector-section">
            <h3>点位与检验</h3>
            <div className="location-card">
              <MapPin size={15} />
              <span>{item.locationName}</span>
            </div>
            <dl className="property-list">
              <div><dt>下次检验</dt><dd className="mono">{item.nextInspectionAt ?? "—"}</dd></div>
              <div><dt>剩余时间</dt><dd className={cn(item.daysToDue != null && item.daysToDue < 0 && "text-danger")}>{dueText(item)}</dd></div>
              <div><dt>最近巡检</dt><dd className="mono">{item.lastInspectionAt}</dd></div>
            </dl>
          </section>
          <section className="inspector-section inspector-actions">
            <ProButton
              size="md"
              active
              activeTint="#4f7de0"
              className="w-full"
              onClick={() => onMaintenance(item)}
              disabled={item.status === "维保中" || inMaintenance}
            >
              <Wrench size={13} /> {inMaintenance ? "已加入送维保草稿" : "送维保"}
            </ProButton>
            <ProButton size="md" className="w-full" onClick={() => onOpenHistory(item)}>
              <History size={13} /> 查看完整履历
            </ProButton>
          </section>
        </>
      ) : (
        <section className="inspector-section timeline">
          <h3>最近变更</h3>
          <Timeline item={item} />
        </section>
      )}
      <div className="inspector-foot">
        <span className={cn("sync-dot", inMaintenance && "is-dirty")} />
        {inMaintenance ? "本地原型状态已更新" : "只读演示数据"}
      </div>
    </aside>
  );
}

export function Timeline({ item }: { item: EquipmentItem }) {
  return (
    <ol className="timeline-list">
      <li>
        <span className="timeline-dot" />
        <div><strong>完成巡检</strong><p>外观与指示正常，未发现合规风险。</p><time>{item.lastInspectionAt} · 巡检员 林晓</time></div>
      </li>
      <li>
        <span className="timeline-dot" />
        <div><strong>检验周期已配置</strong><p>按器材型号执行年度检验规则。</p><time>2026-01-12 · 管理员</time></div>
      </li>
      <li>
        <span className="timeline-dot" />
        <div><strong>启用并绑定点位</strong><p>{item.locationName}</p><time>{item.commissionedAt} · 安全员 周宁</time></div>
      </li>
    </ol>
  );
}

export function DetailDrawer({
  item,
  onClose,
  onMaintenance,
  maintenanceIds,
}: {
  item: EquipmentItem | null;
  onClose: () => void;
  onMaintenance: (item: EquipmentItem) => void;
  maintenanceIds: string[];
}) {
  if (!item) return null;
  const inMaintenance = maintenanceIds.includes(item.id);
  return (
    <div className="drawer-layer" role="presentation" onMouseDown={onClose}>
      <aside className="detail-drawer" role="dialog" aria-modal="true" aria-label={`${item.equipmentNo} 器材详情`} onMouseDown={(event) => event.stopPropagation()}>
        <header className="drawer-header">
          <div>
            <span className="inspector-eyebrow">器材详情</span>
            <h2>{item.equipmentNo}</h2>
          </div>
          <button type="button" className="icon-button" onClick={onClose} aria-label="关闭详情"><X size={16} /></button>
        </header>
        <div className="drawer-body">
          <div className="drawer-title-row">
            <div><strong>{item.modelName}</strong><span>{item.modelSpec}</span></div>
            <RiskBadge risk={item.risk} light />
          </div>
          <dl className="drawer-properties">
            <div><dt><MapPin size={13} /> 点位</dt><dd>{item.locationName}</dd></div>
            <div><dt><Clock3 size={13} /> 下次检验</dt><dd className="mono">{item.nextInspectionAt ?? "—"} · {dueText(item)}</dd></div>
            <div><dt><ShieldCheck size={13} /> 生命周期</dt><dd><StageBadge stage={item.status} light /></dd></div>
            <div><dt><SlidersHorizontal size={13} /> 序列号</dt><dd className="mono">{item.serialNo}</dd></div>
          </dl>
          <section className="drawer-timeline">
            <h3>履历时间线</h3>
            <Timeline item={item} />
          </section>
        </div>
        <footer className="drawer-footer">
          <span>{inMaintenance ? "已加入送维保草稿" : "原型不会写入真实业务数据"}</span>
          <ProButton
            size="md"
            active
            activeTint="#4f7de0"
            disabled={item.status === "维保中" || inMaintenance}
            onClick={() => onMaintenance(item)}
          >
            <Wrench size={13} /> 送维保
          </ProButton>
        </footer>
      </aside>
    </div>
  );
}

export function Toast({ message, onClose }: { message: string | null; onClose: () => void }) {
  if (!message) return null;
  return (
    <div className="prototype-toast" role="status">
      <CheckCircle2 size={16} />
      <span>{message}</span>
      <button type="button" onClick={onClose} aria-label="关闭提示"><X size={13} /></button>
    </div>
  );
}

export function SectionHeading({
  eyebrow,
  title,
  description,
  actions,
  tone = "dark",
}: {
  eyebrow?: string;
  title: string;
  description?: string;
  actions?: ReactNode;
  tone?: Tone;
}) {
  return (
    <header className={cn("section-heading", `section-heading-${tone}`)}>
      <div>
        {eyebrow && <span className="section-eyebrow">{eyebrow}</span>}
        <h1>{title}</h1>
        {description && <p>{description}</p>}
      </div>
      {actions && <div className="section-actions">{actions}</div>}
    </header>
  );
}

export function TextLink({ children, onClick }: { children: ReactNode; onClick: () => void }) {
  return <button type="button" className="text-link" onClick={onClick}>{children}<ArrowUpRight size={12} /></button>;
}

export function SelectedCheck({ checked }: { checked: boolean }) {
  return <span className={cn("fake-check", checked && "is-checked")}>{checked && <Check size={10} />}</span>;
}
