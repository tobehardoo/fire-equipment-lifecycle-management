<script setup lang="ts">
import { computed, onMounted, reactive, ref } from "vue";
import { createFacility, createFacilityLocation, getFacility, listFacilities, listFacilityCategories, replaceFacilityCoverage, saveFacilityArea,
  saveFacilityCircuit, updateFacility, type FacilityArea, type FacilityCatalog, type FacilityCircuit,
  type FacilityCategoryOption, type FacilityDetails, type FacilitySystem } from "../api/facilities";
import { useRole } from "../hooks/useRole";
import "../styles/facilityOperations.css";

const { can } = useRole();
const library = ref<FacilityCatalog>({ systems: [], locations: [] });
const categories = ref<FacilityCategoryOption[]>([]);
const building = ref("");
const selectedSystem = ref<number | null>(null);
const detail = ref<FacilityDetails | null>(null);
const pending = ref(false);
const saving = ref(false);
const error = ref("");
const feedback = ref("");
const coveredAreas = ref<number[]>([]);
const locationEditor = ref(false);
const locationDraft = reactive({ building: "", name: "", locationCode: "" });
let detailLoad = 0;

type CatalogType = "system" | "circuit" | "area";
type CatalogItem = FacilityArea | FacilityCircuit | FacilitySystem;
type CatalogEditor = { kind: CatalogType; id: number | null; code: string; name: string; category: string;
  floor: string; locationId: number | null };
const editor = ref<CatalogEditor | null>(null);
const coverageCircuit = ref<FacilityCircuit | null>(null);
const names: Record<CatalogType, string> = { system: "设施系统", circuit: "回路", area: "保护区域" };
const canCreateSystem = computed(() => can("facility.catalog.manage"));
const editable = computed(() => detail.value != null && can("facility.catalog.manage", detail.value.system.locationId));
const creatableLocations = computed(() => library.value.locations.filter((location) => can("facility.catalog.manage", location.id)));
const canEditDraft = computed(() => editor.value?.kind === "system" && editor.value.id === null ? canCreateSystem.value : editable.value);
const canCreateLocation = computed(() => can("masterdata.manage"));
const buildings = computed(() => [...new Set(library.value.locations.map((location) => location.building))]);
const visibleSystems = computed(() => library.value.systems.filter((system) => !building.value || system.building === building.value));
const categoryLabel = (code: string) => categories.value.find((entry) => entry.code === code)?.label || "其他设施";

async function selectSystem(id: number | null) {
  const request = ++detailLoad;
  selectedSystem.value = id;
  detail.value = null;
  editor.value = null;
  locationEditor.value = false;
  coverageCircuit.value = null;
  pending.value = id !== null;
  if (id === null) return;
  try {
    const found = await getFacility(id);
    if (request === detailLoad) detail.value = found;
  } catch (cause) {
    if (request === detailLoad) error.value = String((cause as Error).message ?? cause);
  } finally {
    if (request === detailLoad) pending.value = false;
  }
}

async function refresh(id = selectedSystem.value) {
  error.value = "";
  pending.value = true;
  try {
    library.value = await listFacilities();
    const wanted = visibleSystems.value.find((system) => system.id === id) ?? visibleSystems.value[0];
    await selectSystem(wanted?.id ?? null);
  } catch (cause) {
    error.value = String((cause as Error).message ?? cause);
    pending.value = false;
  }
}

function changeBuilding() {
  const wanted = visibleSystems.value.find((system) => system.id === selectedSystem.value) ?? visibleSystems.value[0];
  error.value = "";
  void selectSystem(wanted?.id ?? null);
}

function startEditor(kind: CatalogType, item?: CatalogItem) {
  if (kind === "system" && !item ? !canCreateSystem.value : !editable.value) return;
  locationEditor.value = false;
  coverageCircuit.value = null;
  feedback.value = "";
  error.value = "";
  editor.value = {
    kind, id: item?.id ?? null, code: item?.code ?? "", name: item?.name ?? "",
    category: item && "category" in item ? item.category : "other",
    floor: item && "floor" in item ? item.floor ?? "" : "",
    locationId: item && "locationId" in item ? item.locationId : null,
  };
}

function startLocation() {
  if (!canCreateLocation.value) return;
  editor.value = null;
  coverageCircuit.value = null;
  feedback.value = "";
  error.value = "";
  Object.assign(locationDraft, { building: "", name: "", locationCode: "" });
  locationEditor.value = true;
}

async function saveLocation() {
  if (!canCreateLocation.value || !locationDraft.building || !locationDraft.locationCode || !locationDraft.name || saving.value) return;
  saving.value = true;
  error.value = "";
  try {
    const created = await createFacilityLocation({ ...locationDraft });
    building.value = created.building;
    await refresh(null);
    if (library.value.locations.some((location) => location.id === created.id)) {
      startEditor("system");
      if (editor.value) editor.value.locationId = created.id;
      feedback.value = `已登记楼栋 ${created.building} 的关联点位，可以继续新增设施系统。`;
    }
  } catch (cause) {
    error.value = String((cause as Error).message ?? cause);
  } finally {
    saving.value = false;
  }
}

async function saveItem() {
  const draft = editor.value;
  if (!draft || !canEditDraft.value || saving.value || !draft.code.trim() || !draft.name.trim()) return;
  const payload = { code: draft.code.trim(), name: draft.name.trim() };
  const host = selectedSystem.value;
  if (draft.kind === "system" && draft.id === null && (draft.locationId === null || !can("facility.catalog.manage", draft.locationId))) return;
  if (draft.kind !== "system" && host === null) return;
  saving.value = true;
  error.value = "";
  try {
    let openId = host;
    if (draft.kind === "system") {
      if (draft.id !== null) {
        openId = (await updateFacility(draft.id, { ...payload, category: draft.category })).id;
      } else if (draft.locationId !== null) {
        const created = await createFacility({ ...payload, locationId: draft.locationId, category: draft.category });
        building.value = created.building;
        openId = created.id;
      }
    } else if (host !== null && draft.kind === "circuit") {
      await saveFacilityCircuit(host, draft.id, payload);
    } else if (host !== null) {
      await saveFacilityArea(host, draft.id, { ...payload, floor: draft.floor.trim() || null });
    }
    editor.value = null;
    feedback.value = `${names[draft.kind]}已保存`;
    await refresh(openId);
  } catch (cause) {
    error.value = String((cause as Error).message ?? cause);
  } finally {
    saving.value = false;
  }
}

function beginCoverage(circuit: FacilityCircuit) {
  if (!editable.value) return;
  locationEditor.value = false;
  editor.value = null;
  feedback.value = "";
  error.value = "";
  coverageCircuit.value = circuit;
  coveredAreas.value = detail.value?.coverage.filter((row) => row.circuitId === circuit.id).map((row) => row.areaId) ?? [];
}

async function saveCoverage() {
  if (!editable.value) return;
  const current = selectedSystem.value;
  const circuit = coverageCircuit.value;
  if (current === null || !circuit || saving.value) return;
  saving.value = true;
  error.value = "";
  try {
    await replaceFacilityCoverage(current, circuit.id, coveredAreas.value, circuit.coverageVersion);
    feedback.value = `已保存回路 ${circuit.code} 的覆盖关系`;
    await selectSystem(current);
  } catch (cause) {
    error.value = String((cause as Error).message ?? cause);
  } finally {
    saving.value = false;
  }
}

function areaLabels(circuit: FacilityCircuit) {
  return detail.value?.coverage.filter((row) => row.circuitId === circuit.id).map((row) => row.areaName).join("、") || "尚未配置";
}

onMounted(() => {
  void refresh();
  void listFacilityCategories().then((result) => { categories.value = result; })
    .catch((cause: unknown) => { error.value = cause instanceof Error ? cause.message : "无法加载设施类别"; });
});
</script>

<template>
  <section class="facility-workspace" aria-label="设施档案" :aria-busy="pending || saving">
    <div class="facility-heading">
      <p class="facility-muted">回路与保护区域的对应关系用于核实设施故障的影响范围。</p>
      <div class="facility-inline">
        <button type="button" class="facility-button" :disabled="pending || saving" @click="refresh()">刷新档案</button>
        <button v-if="canCreateLocation" type="button" class="facility-button" :disabled="saving" @click="startLocation">新增楼栋点位</button>
        <button v-if="canCreateSystem" type="button" class="facility-button is-primary" :disabled="saving" @click="startEditor('system')">新增设施系统</button>
      </div>
    </div>

    <p v-if="error" class="facility-message is-error" role="alert">{{ error }}</p>
    <p v-if="feedback" class="facility-message" role="status">{{ feedback }}</p>

    <section v-if="locationEditor && canCreateLocation" class="facility-pane">
      <header><h2>新增楼栋点位</h2><p class="facility-muted">登记一个可用于设施归属和楼栋权限的关联点位。</p></header>
      <form class="facility-body facility-form" aria-label="新增楼栋点位" @submit.prevent="saveLocation">
        <label class="facility-field">楼栋名称<input v-model.trim="locationDraft.building" maxlength="50" required /></label>
        <div class="facility-fields">
          <label class="facility-field">点位编号<input v-model.trim="locationDraft.locationCode" maxlength="50" required /></label>
          <label class="facility-field">点位名称<input v-model.trim="locationDraft.name" maxlength="100" required /></label>
        </div>
        <div class="facility-inline">
          <button class="facility-button is-primary" :disabled="saving">保存点位</button>
          <button type="button" class="facility-button" :disabled="saving" @click="locationEditor = false">取消</button>
        </div>
      </form>
    </section>

    <section v-if="editor && canEditDraft" class="facility-pane">
      <header><h2>{{ editor.id === null ? '新增' : '编辑' }}{{ names[editor.kind] }}</h2></header>
      <form class="facility-body facility-form" :aria-label="`${editor.id === null ? '新增' : '编辑'}${names[editor.kind]}`" @submit.prevent="saveItem">
        <label v-if="editor.kind === 'system' && editor.id === null" class="facility-field">
          所属楼栋与关联点位
          <select v-model="editor.locationId" required>
            <option :value="null" disabled>请选择点位</option>
            <option v-for="location in creatableLocations" :key="location.id" :value="location.id">{{ location.building }} · {{ location.name }} ({{ location.code }})</option>
          </select>
        </label>
        <div class="facility-fields">
          <label class="facility-field">{{ names[editor.kind] }}编号<input v-model.trim="editor.code" maxlength="64" required /></label>
          <label class="facility-field">{{ names[editor.kind] }}名称<input v-model.trim="editor.name" maxlength="120" required /></label>
        </div>
        <label v-if="editor.kind === 'system'" class="facility-field">设施类别
          <select v-model="editor.category" required :disabled="!categories.length">
            <option v-for="category in categories" :key="category.code" :value="category.code">{{ category.label }}</option>
          </select>
        </label>
        <label v-if="editor.kind === 'area'" class="facility-field">楼层<input v-model.trim="editor.floor" maxlength="40" /></label>
        <div class="facility-inline">
          <button class="facility-button is-primary" :disabled="saving || (editor.kind === 'system' && !categories.length)">保存{{ names[editor.kind] }}</button>
          <button type="button" class="facility-button" :disabled="saving" @click="editor = null">取消</button>
        </div>
      </form>
    </section>

    <div class="facility-split">
      <aside class="facility-pane" aria-label="设施系统列表">
        <header><h2>设施系统</h2></header>
        <div class="facility-body facility-stack">
          <label class="facility-field">楼栋
            <select v-model="building" :disabled="saving" @change="changeBuilding">
              <option value="">全部楼栋</option>
              <option v-for="item in buildings" :key="item" :value="item">{{ item }}</option>
            </select>
          </label>
          <p v-if="!visibleSystems.length" class="facility-muted">{{ pending ? '正在读取设施档案…' : '当前范围暂无设施系统' }}</p>
          <button v-for="system in visibleSystems" :key="system.id" type="button" class="facility-system-pick"
            :aria-pressed="system.id === selectedSystem" :disabled="saving" @click="selectSystem(system.id)">
            <strong>{{ system.name }}</strong>
            <span>{{ system.building }} · {{ categoryLabel(system.category) }} · <span class="facility-code">{{ system.code }}</span></span>
          </button>
        </div>
      </aside>

      <div v-if="detail" class="facility-stack">
        <section class="facility-pane" aria-label="回路档案">
          <header class="facility-heading">
            <div><h2>{{ detail.system.name }}</h2><p class="facility-muted">{{ detail.system.building }} · {{ categoryLabel(detail.system.category) }} · <span class="facility-code">{{ detail.system.code }}</span></p></div>
            <button v-if="editable" type="button" class="facility-button" :disabled="saving" @click="startEditor('system', detail.system)">编辑系统</button>
          </header>
          <div class="facility-body facility-heading">
            <h3>回路档案</h3>
            <button v-if="editable" type="button" class="facility-button" :disabled="saving" @click="startEditor('circuit')">新增回路</button>
          </div>
          <p v-if="!detail.circuits.length" class="facility-empty">暂无回路</p>
          <div v-else class="facility-table-wrap">
            <table class="facility-table">
              <thead><tr><th scope="col">回路</th><th scope="col">保护区域</th><th scope="col">覆盖版本</th><th v-if="editable" scope="col">操作</th></tr></thead>
              <tbody><tr v-for="circuit in detail.circuits" :key="circuit.id">
                <td><strong>{{ circuit.name }}</strong><br /><span class="facility-code">{{ circuit.code }}</span></td>
                <td>{{ areaLabels(circuit) }}</td>
                <td class="facility-code">版本 {{ circuit.coverageVersion }}</td>
                <td v-if="editable"><div class="facility-inline">
                  <button type="button" class="facility-button" :disabled="saving" @click="startEditor('circuit', circuit)">编辑</button>
                  <button type="button" class="facility-button" :aria-label="`配置回路 ${circuit.code} 的覆盖关系`" :disabled="saving" @click="beginCoverage(circuit)">配置覆盖</button>
                </div></td>
              </tr></tbody>
            </table>
          </div>
          <form v-if="coverageCircuit && editable" class="facility-body facility-form coverage-editor" aria-label="回路覆盖关系" @submit.prevent="saveCoverage">
            <h3>{{ coverageCircuit.name }}的覆盖关系</h3>
            <fieldset>
              <legend>选择保护区域</legend>
              <p v-if="!detail.areas.length" class="facility-muted">请先新增保护区域。</p>
              <label v-for="area in detail.areas" :key="area.id" class="facility-choice">
                <input v-model="coveredAreas" type="checkbox" name="coverage-area" :value="area.id" />
                <span>{{ area.name }} <span class="facility-code">{{ area.code }}</span><template v-if="area.floor"> · {{ area.floor }}</template></span>
              </label>
            </fieldset>
            <div class="facility-inline">
              <button class="facility-button is-primary" :disabled="saving || !detail.areas.length">保存覆盖关系</button>
              <button type="button" class="facility-button" :disabled="saving" @click="coverageCircuit = null">取消</button>
            </div>
          </form>
        </section>

        <section class="facility-pane" aria-label="保护区域档案">
          <header class="facility-heading">
            <h2>保护区域</h2>
            <button v-if="editable" type="button" class="facility-button" :disabled="saving" @click="startEditor('area')">新增保护区域</button>
          </header>
          <p v-if="!detail.areas.length" class="facility-empty">暂无保护区域</p>
          <div v-else class="facility-table-wrap"><table class="facility-table">
            <thead><tr><th scope="col">区域</th><th scope="col">楼层</th><th v-if="editable" scope="col">操作</th></tr></thead>
            <tbody><tr v-for="area in detail.areas" :key="area.id">
              <td><strong>{{ area.name }}</strong><br /><span class="facility-code">{{ area.code }}</span></td><td>{{ area.floor || '—' }}</td>
              <td v-if="editable"><button type="button" class="facility-button" :aria-label="`编辑保护区域 ${area.name}`" :disabled="saving" @click="startEditor('area', area)">编辑</button></td>
            </tr></tbody>
          </table></div>
        </section>
      </div>
      <div v-else class="facility-pane facility-empty">{{ pending ? '正在读取系统详情…' : '选择设施系统后查看回路与保护区域。' }}</div>
    </div>
  </section>
</template>

<style scoped>
.facility-system-pick { display: grid; gap: var(--space-1); width: 100%; padding: var(--space-3); background: var(--color-surface); border: 1px solid var(--color-line); border-inline-start: 3px solid var(--color-line-strong); border-radius: var(--radius-sm); text-align: start; font: inherit; color: var(--color-ink-2); cursor: pointer; }
.facility-system-pick[aria-pressed="true"] { border-inline-start-color: var(--color-brand); background: var(--color-brand-soft); }
.facility-system-pick > span { color: var(--color-ink-3); overflow-wrap: anywhere; }
.coverage-editor { background: var(--color-bg-sunken); border-top: 1px solid var(--color-line); }
</style>
