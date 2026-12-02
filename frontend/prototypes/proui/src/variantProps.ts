import type { EquipmentItem, Risk } from "./data";

export interface VariantProps {
  items: EquipmentItem[];
  query: string;
  onQueryChange: (value: string) => void;
  risk: Risk | "all";
  onRiskChange: (risk: Risk | "all") => void;
  selectedId: string;
  onSelect: (id: string) => void;
  onOpen: (item: EquipmentItem) => void;
  onMaintenance: (item: EquipmentItem) => void;
  maintenanceIds: string[];
  notify: (message: string) => void;
}
