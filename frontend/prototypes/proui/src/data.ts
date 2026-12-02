export type Risk = "ok" | "soon" | "over" | "aged" | "noloc";
export type Stage = "待入库" | "在库" | "在用" | "维保中" | "待报废" | "已报废";
export type VariantKey = "workbench" | "ledger" | "spatial";

export interface EquipmentItem {
  id: string;
  equipmentNo: string;
  modelName: string;
  modelSpec: string;
  locationName: string;
  building: string;
  floor: string;
  zone: string;
  status: Stage;
  risk: Risk;
  daysToDue: number | null;
  nextInspectionAt: string | null;
  serialNo: string;
  manufacturer: string;
  commissionedAt: string;
  lastInspectionAt: string;
  x: number;
  y: number;
}

export const riskMeta: Record<Risk, { label: string; color: string; soft: string; rank: number }> = {
  ok: { label: "正常", color: "#7bc98a", soft: "#20372a", rank: 0 },
  soon: { label: "临期", color: "#e2b566", soft: "#3b3223", rank: 1 },
  over: { label: "超期", color: "#ef7c74", soft: "#402927", rank: 2 },
  aged: { label: "超龄未报废", color: "#d68fa4", soft: "#3d2930", rank: 3 },
  noloc: { label: "点位缺失", color: "#9aa7b8", soft: "#2d3540", rank: 4 },
};

export const stageTone: Record<Stage, string> = {
  待入库: "#a9b4c4",
  在库: "#79a7d8",
  在用: "#7bc98a",
  维保中: "#e2b566",
  待报废: "#d68fa4",
  已报废: "#777777",
};

export const equipment: EquipmentItem[] = [
  {
    id: "eq-0031",
    equipmentNo: "XF-A-0031",
    modelName: "手提式干粉灭火器",
    modelSpec: "MFZ/ABC4",
    locationName: "研发中心 · A座 · 3F · 东侧走廊",
    building: "A座",
    floor: "3F",
    zone: "东侧走廊",
    status: "在用",
    risk: "over",
    daysToDue: -6,
    nextInspectionAt: "2026-11-19",
    serialNo: "MFZ4-24-08317",
    manufacturer: "江盾消防",
    commissionedAt: "2024-03-18",
    lastInspectionAt: "2026-05-19",
    x: 78,
    y: 22,
  },
  {
    id: "eq-0044",
    equipmentNo: "XF-A-0044",
    modelName: "手提式水基灭火器",
    modelSpec: "MSWZ/3",
    locationName: "研发中心 · A座 · 3F · 茶水间",
    building: "A座",
    floor: "3F",
    zone: "茶水间",
    status: "在用",
    risk: "soon",
    daysToDue: 8,
    nextInspectionAt: "2026-12-03",
    serialNo: "MSWZ3-25-01142",
    manufacturer: "蓝狮消防",
    commissionedAt: "2025-01-09",
    lastInspectionAt: "2026-06-03",
    x: 57,
    y: 43,
  },
  {
    id: "eq-0057",
    equipmentNo: "XF-A-0057",
    modelName: "手提式干粉灭火器",
    modelSpec: "MFZ/ABC4",
    locationName: "未绑定点位",
    building: "A座",
    floor: "3F",
    zone: "待确认",
    status: "在库",
    risk: "noloc",
    daysToDue: 42,
    nextInspectionAt: "2027-01-06",
    serialNo: "MFZ4-25-09206",
    manufacturer: "江盾消防",
    commissionedAt: "2025-02-21",
    lastInspectionAt: "2026-07-06",
    x: 24,
    y: 70,
  },
  {
    id: "eq-0063",
    equipmentNo: "XF-A-0063",
    modelName: "推车式干粉灭火器",
    modelSpec: "MFTZ/ABC35",
    locationName: "研发中心 · A座 · 3F · 北侧楼梯口",
    building: "A座",
    floor: "3F",
    zone: "北侧楼梯口",
    status: "在用",
    risk: "over",
    daysToDue: -2,
    nextInspectionAt: "2026-11-23",
    serialNo: "MFTZ35-23-04481",
    manufacturer: "金斧消防",
    commissionedAt: "2023-08-12",
    lastInspectionAt: "2026-05-23",
    x: 18,
    y: 18,
  },
  {
    id: "eq-0072",
    equipmentNo: "XF-A-0072",
    modelName: "手提式二氧化碳灭火器",
    modelSpec: "MT/5",
    locationName: "研发中心 · A座 · 3F · 配电间",
    building: "A座",
    floor: "3F",
    zone: "配电间",
    status: "待报废",
    risk: "over",
    daysToDue: -18,
    nextInspectionAt: "2026-11-07",
    serialNo: "MT5-20-03015",
    manufacturer: "蓝狮消防",
    commissionedAt: "2020-04-02",
    lastInspectionAt: "2026-04-07",
    x: 86,
    y: 66,
  },
  {
    id: "eq-0088",
    equipmentNo: "XF-B-0088",
    modelName: "手提式干粉灭火器",
    modelSpec: "MFZ/ABC4",
    locationName: "研发中心 · B座 · 2F · 西侧走廊",
    building: "B座",
    floor: "2F",
    zone: "西侧走廊",
    status: "在用",
    risk: "soon",
    daysToDue: 21,
    nextInspectionAt: "2026-12-16",
    serialNo: "MFZ4-24-06120",
    manufacturer: "江盾消防",
    commissionedAt: "2024-06-11",
    lastInspectionAt: "2026-06-16",
    x: 72,
    y: 28,
  },
  {
    id: "eq-0103",
    equipmentNo: "XF-B-0103",
    modelName: "手提式水基灭火器",
    modelSpec: "MSWZ/3",
    locationName: "研发中心 · B座 · 2F · 实验室外",
    building: "B座",
    floor: "2F",
    zone: "实验室外",
    status: "维保中",
    risk: "soon",
    daysToDue: 5,
    nextInspectionAt: "2026-11-30",
    serialNo: "MSWZ3-23-07714",
    manufacturer: "蓝狮消防",
    commissionedAt: "2023-11-05",
    lastInspectionAt: "2026-05-30",
    x: 34,
    y: 35,
  },
  {
    id: "eq-0112",
    equipmentNo: "XF-B-0112",
    modelName: "手提式干粉灭火器",
    modelSpec: "MFZ/ABC4",
    locationName: "研发中心 · B座 · 2F · 会议室",
    building: "B座",
    floor: "2F",
    zone: "会议室",
    status: "在用",
    risk: "ok",
    daysToDue: 96,
    nextInspectionAt: "2027-03-01",
    serialNo: "MFZ4-25-01277",
    manufacturer: "金斧消防",
    commissionedAt: "2025-03-14",
    lastInspectionAt: "2026-06-01",
    x: 45,
    y: 72,
  },
  {
    id: "eq-0021",
    equipmentNo: "XF-C-0021",
    modelName: "推车式干粉灭火器",
    modelSpec: "MFTZ/ABC35",
    locationName: "研发中心 · C座 · 1F · 地下车库入口",
    building: "C座",
    floor: "1F",
    zone: "车库入口",
    status: "在用",
    risk: "aged",
    daysToDue: 132,
    nextInspectionAt: "2027-04-06",
    serialNo: "MFTZ35-14-00908",
    manufacturer: "江盾消防",
    commissionedAt: "2014-02-10",
    lastInspectionAt: "2026-04-06",
    x: 61,
    y: 20,
  },
  {
    id: "eq-0009",
    equipmentNo: "XF-C-0009",
    modelName: "手提式二氧化碳灭火器",
    modelSpec: "MT/5",
    locationName: "研发中心 · C座 · 1F · 前台",
    building: "C座",
    floor: "1F",
    zone: "前台",
    status: "在用",
    risk: "ok",
    daysToDue: 154,
    nextInspectionAt: "2027-04-28",
    serialNo: "MT5-25-02033",
    manufacturer: "蓝狮消防",
    commissionedAt: "2025-05-20",
    lastInspectionAt: "2026-06-20",
    x: 27,
    y: 52,
  },
];

export const todos = [
  { id: "todo-1", type: "巡检", title: "东侧走廊月度巡检", equipmentNo: "XF-A-0031", due: "今天 16:00", priority: "高" },
  { id: "todo-2", type: "维保", title: "二氧化碳灭火器报批报废", equipmentNo: "XF-A-0072", due: "明天 10:00", priority: "高" },
  { id: "todo-3", type: "巡检", title: "茶水间灭火器临期巡检", equipmentNo: "XF-A-0044", due: "12月3日", priority: "中" },
  { id: "todo-4", type: "维保", title: "水基灭火器充装", equipmentNo: "XF-B-0103", due: "11月30日", priority: "中" },
];

export const variantMeta: Record<VariantKey, { key: string; name: string; description: string }> = {
  workbench: { key: "A", name: "工作台", description: "深色三栏 · 表格与属性检查器" },
  ledger: { key: "B", name: "台账", description: "浅色全宽 · 筛选与详情抽屉" },
  spatial: { key: "C", name: "点位态势", description: "空间视图 · 楼层与风险定位" },
};

export function dueText(item: EquipmentItem) {
  if (item.daysToDue == null) return "—";
  if (item.daysToDue < 0) return `${Math.abs(item.daysToDue)} 天前超期`;
  return `${item.daysToDue} 天`;
}

export function filterEquipment(items: EquipmentItem[], query: string, risk: Risk | "all") {
  const keyword = query.trim().toLowerCase();
  return items.filter((item) => {
    const matchesRisk = risk === "all" || item.risk === risk;
    const matchesQuery =
      !keyword ||
      [item.equipmentNo, item.modelName, item.modelSpec, item.locationName, item.serialNo]
        .join(" ")
        .toLowerCase()
        .includes(keyword);
    return matchesRisk && matchesQuery;
  });
}
