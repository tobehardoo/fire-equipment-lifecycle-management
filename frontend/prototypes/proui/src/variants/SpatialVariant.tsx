import { useMemo, useState, type CSSProperties } from "react";
import {
  Building2,
  Check,
  ChevronDown,
  ChevronRight,
  Crosshair,
  Layers3,
  LocateFixed,
  MapPin,
  Minus,
  Plus,
  ShieldCheck,
  Wrench,
} from "lucide-react";
import { ProButton } from "../components/ui/pro-button";
import {
  FilterChips,
  PrototypeTitlebar,
  RiskBadge,
  SearchField,
  StageBadge,
} from "../components/Shared";
import { dueText, equipment, riskMeta, type Risk } from "../data";
import { cn } from "../lib/utils";
import type { VariantProps } from "../variantProps";

const buildingFloors: Record<string, string[]> = {
  A座: ["3F", "2F", "1F"],
  B座: ["2F", "1F"],
  C座: ["1F"],
};

export function SpatialVariant(props: VariantProps) {
  const [building, setBuilding] = useState("A座");
  const [floor, setFloor] = useState("3F");
  const visibleItems = props.items.filter((item) => item.building === building && item.floor === floor && item.risk !== "noloc");
  const selected = visibleItems.find((item) => item.id === props.selectedId) ?? visibleItems[0] ?? null;
  const priorityItems = useMemo(
    () => [...props.items].sort((a, b) => riskMeta[b.risk].rank - riskMeta[a.risk].rank || (a.daysToDue ?? 999) - (b.daysToDue ?? 999)).slice(0, 5),
    [props.items],
  );

  const chooseBuilding = (nextBuilding: string) => {
    const nextFloor = buildingFloors[nextBuilding][0];
    setBuilding(nextBuilding);
    setFloor(nextFloor);
    const first = props.items.find((item) => item.building === nextBuilding && item.floor === nextFloor);
    if (first) props.onSelect(first.id);
  };

  return (
    <div className="spatial-shell">
      <PrototypeTitlebar right={<span className="titlebar-sync"><span /> 点位已同步</span>} />
      <header className="spatial-toolbar">
        <div className="spatial-title"><MapPin size={15} /><strong>点位态势</strong><span>研发中心</span></div>
        <SearchField value={props.query} onChange={props.onQueryChange} placeholder="搜索器材 / 点位" />
        <div className="spatial-toolbar-actions">
          <ProButton size="md" onClick={() => props.notify("已重置地图视野")}><LocateFixed size={13} /> 回到全局</ProButton>
          <ProButton size="md" active activeTint="#4f7de0" onClick={() => props.notify("已导出点位风险清单")}><Layers3 size={13} /> 风险清单</ProButton>
        </div>
      </header>
      <div className="spatial-scopebar"><FilterChips value={props.risk} onChange={props.onRiskChange} /><span>点击器材标记查看详情 · 颜色代表合规风险</span></div>

      <div className="spatial-grid">
        <aside className="building-sidebar">
          <div className="building-sidebar-heading"><span>楼栋</span><small>{props.items.length} 台匹配</small></div>
          {Object.keys(buildingFloors).map((name) => {
            const items = props.items.filter((item) => item.building === name);
            const riskCount = items.filter((item) => item.risk !== "ok").length;
            return (
              <button key={name} type="button" className={cn("building-card", building === name && "is-active")} onClick={() => chooseBuilding(name)}>
                <span className="building-icon"><Building2 size={18} /></span>
                <span><strong>{name}</strong><small>{buildingFloors[name].length} 个楼层 · {items.length} 台器材</small></span>
                {riskCount > 0 && <em>{riskCount}</em>}
              </button>
            );
          })}
          <div className="building-summary">
            <span className="sidebar-label">风险概览</span>
            {(["over", "soon", "aged", "noloc"] as Risk[]).map((risk) => {
              const count = props.items.filter((item) => item.risk === risk).length;
              return (
                <div key={risk}><span><i style={{ background: riskMeta[risk].color }} />{riskMeta[risk].label}</span><strong>{count.toString().padStart(2, "0")}</strong></div>
              );
            })}
          </div>
          <div className="map-note"><ShieldCheck size={17} /><p>点位缺失的器材不会出现在地图上，请在器材台账中补绑。</p></div>
        </aside>

        <main className="map-main">
          <header className="map-header">
            <div><span className="section-eyebrow">FLOOR OVERVIEW</span><h1>{building} · {floor}</h1><p>{visibleItems.length} 台器材 · {new Set(visibleItems.map((item) => item.zone)).size} 个区域</p></div>
            <div className="map-header-controls">
              <select className="mobile-building-select" aria-label="楼栋筛选" value={building} onChange={(event) => chooseBuilding(event.target.value)}>
                {Object.keys(buildingFloors).map((name) => <option key={name} value={name}>{name}</option>)}
              </select>
              <div className="floor-switcher">
                {buildingFloors[building].map((item) => <button key={item} type="button" className={cn(floor === item && "is-active")} onClick={() => setFloor(item)}>{item}</button>)}
              </div>
            </div>
          </header>

          <div className="floor-plan">
            <div className="plan-grid" />
            <div className="room room-meeting"><span>会议室</span></div>
            <div className="room room-office"><span>开放办公区</span><small>42 个工位</small></div>
            <div className="room room-pantry"><span>茶水间</span></div>
            <div className="room room-stair"><span>楼梯口</span></div>
            <div className="room room-power"><span>配电间</span></div>
            <div className="room room-storage"><span>器材间</span></div>
            <div className="plan-corridor"><span>东侧走廊</span></div>
            {visibleItems.map((item) => (
              <button
                key={item.id}
                type="button"
                className={cn("map-marker", selected?.id === item.id && "is-selected")}
                style={{ left: `${item.x}%`, top: `${item.y}%`, "--marker-color": riskMeta[item.risk].color } as CSSProperties}
                onClick={() => props.onSelect(item.id)}
                aria-label={`${item.equipmentNo} ${riskMeta[item.risk].label}`}
              >
                <span className="marker-pulse" />
                <span className="marker-core"><ShieldCheck size={13} /></span>
                <span className="marker-label">{item.equipmentNo}<small>{item.zone}</small></span>
              </button>
            ))}
            {visibleItems.length === 0 && <div className="map-empty"><MapPin size={26} /><strong>当前楼层没有匹配器材</strong><span>切换楼栋或清空筛选</span></div>}
            <div className="map-compass"><span>N</span><Crosshair size={22} /></div>
            <div className="map-zoom"><button type="button" onClick={() => props.notify("已放大地图")} aria-label="放大"><Plus size={14} /></button><button type="button" onClick={() => props.notify("已缩小地图")} aria-label="缩小"><Minus size={14} /></button></div>
          </div>

          <footer className="map-legend">
            <div>{(["ok", "soon", "over", "aged", "noloc"] as Risk[]).map((risk) => <span key={risk}><i style={{ background: riskMeta[risk].color }} />{riskMeta[risk].label}</span>)}</div>
            <span>示意平面图 · 非真实比例</span>
          </footer>
        </main>

        <aside className="spatial-inspector">
          <header className="spatial-inspector-header"><div><span>优先处置</span><small>按合规风险排序</small></div><ChevronDown size={14} /></header>
          <div className="priority-list">
            {priorityItems.map((item) => (
              <button key={item.id} type="button" className={cn(selected?.id === item.id && "is-active")} onClick={() => {
                if (item.building !== building || item.floor !== floor) {
                  setBuilding(item.building);
                  setFloor(item.floor);
                }
                props.onSelect(item.id);
              }}>
                <span className="priority-line" style={{ background: riskMeta[item.risk].color }} />
                <span><strong>{item.equipmentNo}</strong><small>{item.locationName}</small></span>
                <em style={{ color: riskMeta[item.risk].color }}>{dueText(item)}</em>
              </button>
            ))}
          </div>
          {selected && (
            <section className="selected-equipment-card">
              <header><span>当前器材</span><RiskBadge risk={selected.risk} /></header>
              <h2>{selected.equipmentNo}</h2>
              <p>{selected.modelName} · {selected.modelSpec}</p>
              <div className="selected-location"><MapPin size={13} />{selected.locationName}</div>
              <dl><div><dt>下次检验</dt><dd className="mono">{selected.nextInspectionAt ?? "—"}</dd></div><div><dt>生命周期</dt><dd><StageBadge stage={selected.status} /></dd></div></dl>
              <ProButton size="md" active activeTint="#4f7de0" className="w-full" disabled={selected.status === "维保中" || props.maintenanceIds.includes(selected.id)} onClick={() => props.onMaintenance(selected)}><Wrench size={13} />{props.maintenanceIds.includes(selected.id) ? "已加入送维保草稿" : "送维保"}</ProButton>
              <button type="button" className="selected-detail-link" onClick={() => props.onOpen(selected)}>查看完整履历 <ChevronRight size={12} /></button>
            </section>
          )}
          <footer className="spatial-inspector-foot"><Check size={12} /> 点位数据同步于 11:38</footer>
        </aside>
      </div>
      <footer className="pro-statusbar"><span><Building2 size={11} /> 研发中心 · {building} · {floor}</span><span>{visibleItems.length} 台可见</span><span className="status-selection">{selected?.equipmentNo ?? "未选择"}</span><span className="status-right"><span className="sync-dot" /> 本地演示 · 未连接业务接口</span></footer>
    </div>
  );
}
