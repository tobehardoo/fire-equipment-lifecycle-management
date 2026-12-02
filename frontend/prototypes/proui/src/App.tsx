import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { DetailDrawer, Toast } from "./components/Shared";
import { VariantSwitcher } from "./components/VariantSwitcher";
import { equipment, filterEquipment, variantMeta, type EquipmentItem, type Risk, type VariantKey } from "./data";
import { cn } from "./lib/utils";
import { LedgerVariant } from "./variants/LedgerVariant";
import { SpatialVariant } from "./variants/SpatialVariant";
import { WorkbenchVariant } from "./variants/WorkbenchVariant";

// Three Proui-based variants of the fire-safety admin workspace, switchable via ?variant=.
const variantOrder: VariantKey[] = ["workbench", "ledger", "spatial"];

function initialVariant(): VariantKey {
  const value = new URLSearchParams(window.location.search).get("variant");
  return variantOrder.includes(value as VariantKey) ? (value as VariantKey) : "workbench";
}

export default function App() {
  const [variant, setVariant] = useState<VariantKey>(initialVariant);
  const [query, setQuery] = useState("");
  const [risk, setRisk] = useState<Risk | "all">("all");
  const [selectedId, setSelectedId] = useState("eq-0031");
  const [drawerId, setDrawerId] = useState<string | null>(null);
  const [maintenanceIds, setMaintenanceIds] = useState<string[]>([]);
  const [notice, setNotice] = useState<string | null>(null);
  const noticeTimer = useRef<number | null>(null);

  const allItems = useMemo(
    () => equipment.map((item) => maintenanceIds.includes(item.id) ? { ...item, status: "维保中" as const } : item),
    [maintenanceIds],
  );
  const items = useMemo(() => filterEquipment(allItems, query, risk), [allItems, query, risk]);
  const drawerItem = allItems.find((item) => item.id === drawerId) ?? null;

  const changeVariant = useCallback((next: VariantKey) => {
    setVariant(next);
    const url = new URL(window.location.href);
    url.searchParams.set("variant", next);
    window.history.replaceState({}, "", url);
    document.title = `${variantMeta[next].name} · Proui 消防器材原型`;
  }, []);

  const notify = useCallback((message: string) => {
    setNotice(message);
    if (noticeTimer.current) window.clearTimeout(noticeTimer.current);
    noticeTimer.current = window.setTimeout(() => setNotice(null), 2800);
  }, []);

  useEffect(() => {
    document.title = `${variantMeta[variant].name} · Proui 消防器材原型`;
    const onKeyDown = (event: KeyboardEvent) => {
      const target = event.target as HTMLElement | null;
      if (target?.closest("input, textarea, select, [contenteditable='true']")) return;
      if (event.key === "ArrowLeft" || event.key === "ArrowRight") {
        event.preventDefault();
        const index = variantOrder.indexOf(variant);
        const direction = event.key === "ArrowRight" ? 1 : -1;
        changeVariant(variantOrder[(index + direction + variantOrder.length) % variantOrder.length]);
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [changeVariant, variant]);

  useEffect(() => () => {
    if (noticeTimer.current) window.clearTimeout(noticeTimer.current);
  }, []);

  const handleMaintenance = (item: EquipmentItem) => {
    if (maintenanceIds.includes(item.id)) return;
    setMaintenanceIds((current) => [...current, item.id]);
    notify(`${item.equipmentNo} 已加入送维保草稿，生命周期变为「维保中」`);
  };

  const sharedProps = {
    items,
    query,
    onQueryChange: setQuery,
    risk,
    onRiskChange: setRisk,
    selectedId,
    onSelect: setSelectedId,
    onOpen: (item: EquipmentItem) => setDrawerId(item.id),
    onMaintenance: handleMaintenance,
    maintenanceIds,
    notify,
  };

  return (
    <div className={cn("prototype-root", `prototype-${variant}`)}>
      {variant === "workbench" && <WorkbenchVariant {...sharedProps} />}
      {variant === "ledger" && <LedgerVariant {...sharedProps} />}
      {variant === "spatial" && <SpatialVariant {...sharedProps} />}
      <DetailDrawer item={drawerItem} onClose={() => setDrawerId(null)} onMaintenance={handleMaintenance} maintenanceIds={maintenanceIds} />
      <Toast message={notice} onClose={() => setNotice(null)} />
      <VariantSwitcher variant={variant} onChange={changeVariant} />
    </div>
  );
}
