<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { getSceneModel, type SceneModelDetail } from "../api/sceneModels";
import { getActiveScene, getSceneBuildings, getSceneDraft, publishScene, saveSceneDraft,
  type SceneBinding, type SceneDraft, type ScenePublication } from "../api/sceneComposition";
import SceneDraftPreview from "./SceneDraftPreview.vue";

const props = defineProps<{ selectedAsset: SceneModelDetail | null }>();
const buildings = ref<string[]>([]);
const draft = ref<SceneDraft | null>(null);
const active = ref<ScenePublication | null>(null);
const model = ref<SceneModelDetail | null>(null);
const bindings = ref<SceneBinding[]>([]);
const selectedBuilding = ref<string | null>(null);
const busy = ref(false);
const loading = ref(true);
const error = ref("");
const notice = ref("");
const savedState = ref("");
const currentState = computed(() => JSON.stringify({ assetId: model.value?.id ?? null, bindings: bindings.value }));
const dirty = computed(() => savedState.value !== currentState.value);
const nodeConflict = computed(() => {
  const indices = bindings.value.map((item) => item.nodeIndex).filter((index) => index !== null);
  return indices.length !== new Set(indices).size;
});
const complete = computed(() => buildings.value.length > 0 && bindings.value.length === buildings.value.length
  && buildings.value.every((name) => bindings.value.some((item) => item.building === name)) && !nodeConflict.value);
const mode = computed(() => model.value?.sceneType ?? "");
const displayUrl = import.meta.env.DEV
  ? `${window.location.protocol}//${window.location.hostname}:${import.meta.env.VITE_DISPLAY_PORT || "4200"}/display/`
  : "/display/";

function freshBinding(building: string, index: number): SceneBinding {
  const columns = Math.max(1, Math.ceil(Math.sqrt(buildings.value.length)));
  return { building, nodeIndex: null, x: (index % columns) * 20, y: 0,
    z: Math.floor(index / columns) * 20, rotationY: 0, scale: 1 };
}

function fillBuildings() {
  const previous = new Map(bindings.value.map((item) => [item.building, item]));
  bindings.value = buildings.value.map((name, index) => previous.get(name) ?? freshBinding(name, index));
  if (!selectedBuilding.value || !buildings.value.includes(selectedBuilding.value)) {
    selectedBuilding.value = buildings.value[0] ?? null;
  }
}

function updateBinding(building: string, point: { x: number; y: number; z: number }, nodeIndex: number | null) {
  const item = bindings.value.find((binding) => binding.building === building);
  if (!item || !Object.values(point).every(Number.isFinite)) return;
  const occupied = nodeIndex === null ? null : bindings.value.find((binding) => binding.building !== building && binding.nodeIndex === nodeIndex);
  if (occupied) { error.value = `模型节点 #${nodeIndex} 已绑定“${occupied.building}”，请先解除原绑定。`; return; }
  error.value = "";
  item.nodeIndex = nodeIndex;
  item.x = Number(point.x.toFixed(2));
  item.y = Number(point.y.toFixed(2));
  item.z = Number(point.z.toFixed(2));
  selectedBuilding.value = building;
}

async function reload() {
  loading.value = true; error.value = "";
  try {
    const [names, nextDraft, nextActive] = await Promise.all([
      getSceneBuildings(), getSceneDraft(), getActiveScene(),
    ]);
    buildings.value = names;
    draft.value = nextDraft;
    active.value = nextActive;
    bindings.value = nextDraft.bindings.map((item) => ({ ...item }));
    selectedBuilding.value = nextDraft.bindings[0]?.building ?? names[0] ?? null;
    model.value = nextDraft.assetId === null ? null : await getSceneModel(nextDraft.assetId);
    savedState.value = currentState.value;
  } catch (cause) { error.value = cause instanceof Error ? cause.message : "场景草稿加载失败"; }
  finally { loading.value = false; }
}

function useSelected() {
  if (!props.selectedAsset || !props.selectedAsset.enabled) return;
  if (model.value?.id !== props.selectedAsset.id) {
    model.value = props.selectedAsset;
    bindings.value = bindings.value.map((item) => ({ ...item, nodeIndex: null,
      rotationY: props.selectedAsset?.sceneType === "campus" ? 0 : item.rotationY,
      scale: props.selectedAsset?.sceneType === "campus" ? 1 : item.scale }));
  }
  fillBuildings();
  notice.value = "已选用此模型，请核对每栋楼的坐标和节点绑定后保存草稿。";
}

async function save() {
  if (!draft.value || !model.value || busy.value || nodeConflict.value) return;
  busy.value = true; error.value = ""; notice.value = "";
  try {
    const saved = await saveSceneDraft(draft.value.revision, model.value.id, bindings.value);
    draft.value = saved;
    bindings.value = saved.bindings.map((item) => ({ ...item }));
    savedState.value = currentState.value;
    notice.value = "草稿已保存。公开大屏仍读取上一次发布的版本。";
  } catch (cause) { error.value = cause instanceof Error ? cause.message : "保存失败"; }
  finally { busy.value = false; }
}

async function publish() {
  if (!draft.value || dirty.value || !complete.value || busy.value) return;
  if (!window.confirm("确认发布当前草稿？公开大屏将立即读取这个模型和楼栋绑定。")) return;
  busy.value = true; error.value = ""; notice.value = "";
  try {
    active.value = await publishScene(draft.value.revision);
    notice.value = `已发布版本 #${active.value.id}，可以打开公开大屏核对。`;
  } catch (cause) { error.value = cause instanceof Error ? cause.message : "发布失败"; }
  finally { busy.value = false; }
}

onMounted(reload);
</script>

<template>
  <section class="scene-editor" aria-labelledby="scene-editor-title">
    <div class="heading">
      <div>
        <h2 id="scene-editor-title">大厅场景草稿</h2>
        <p>草稿编辑与发布分开。完整园区模型可按节点绑定楼栋；合并网格可使用坐标标记。单栋模型按楼栋坐标复用。</p>
      </div>
      <button type="button" :disabled="busy || loading" @click="reload">刷新草稿</button>
    </div>
    <p v-if="loading" role="status">正在读取场景草稿…</p>
    <p v-if="error" role="alert" class="alert">{{ error }}</p>
    <p v-if="notice" role="status" class="notice">{{ notice }}</p>
    <template v-if="draft && !loading">
      <div class="status-row">
        <span>草稿修订 {{ draft.revision }} · {{ model?.name ?? "尚未选模型" }}</span>
        <span>公开版本 {{ active ? `#${active.id}` : "尚未发布" }}</span>
        <a v-if="active" :href="displayUrl" target="_blank" rel="noopener noreferrer">打开公开大屏 ↗</a>
      </div>
      <div class="actions">
        <button type="button" :disabled="!selectedAsset?.enabled || busy" @click="useSelected">选用上方正在预览的模型</button>
        <button type="button" :disabled="!model || !dirty || busy || nodeConflict" @click="save">{{ busy ? "处理中…" : "保存草稿" }}</button>
        <button type="button" class="publish" :disabled="!model || dirty || !complete || busy" @click="publish">发布到大厅</button>
      </div>
      <p v-if="model && !model.enabled" class="alert">此模型已停用，当前草稿不能再发布。</p>
      <p v-if="!buildings.length">尚无已登记楼栋，不能发布场景。</p>
      <template v-else-if="model">
        <div class="binding-heading">
          <h3>楼栋绑定</h3>
          <button type="button" :disabled="busy" @click="fillBuildings">补齐已登记楼栋</button>
        </div>
        <p class="hint">坐标单位由模型决定。园区模型坐标用于楼栋标记与视角；单栋模型坐标是每个实例的放置位置，旋转单位为度。</p>
        <SceneDraftPreview :model="model" :bindings="bindings" :selected-building="selectedBuilding"
          @select="selectedBuilding = $event"
          @bind-node="(building, index, point) => updateBinding(building, point, index)"
          @place="(building, point) => updateBinding(building, point, null)" />
        <div class="table-wrap">
          <table>
            <thead><tr><th>楼栋</th><th v-if="mode === 'campus'">模型节点</th><th>X</th><th>Y</th><th>Z</th><th v-if="mode === 'building'">旋转 Y</th><th v-if="mode === 'building'">缩放</th></tr></thead>
            <tbody>
              <tr v-for="item in bindings" :key="item.building" :class="{ selected: selectedBuilding === item.building }">
                <th scope="row"><button type="button" class="row-select" :aria-pressed="selectedBuilding === item.building"
                  @click="selectedBuilding = item.building">{{ item.building }}</button></th>
                <td v-if="mode === 'campus'">
                  <select v-model="item.nodeIndex" :aria-label="`${item.building} 模型节点`">
                    <option :value="null">坐标标记</option>
                    <option v-for="node in model.nodes" :key="node.index" :value="node.index">#{{ node.index }} {{ node.name || "未命名节点" }}</option>
                  </select>
                </td>
                <td><input v-model.number="item.x" type="number" step="0.1" :aria-label="`${item.building} X`" /></td>
                <td><input v-model.number="item.y" type="number" step="0.1" :aria-label="`${item.building} Y`" /></td>
                <td><input v-model.number="item.z" type="number" step="0.1" :aria-label="`${item.building} Z`" /></td>
                <td v-if="mode === 'building'"><input v-model.number="item.rotationY" type="number" step="1" :aria-label="`${item.building} 旋转 Y`" /></td>
                <td v-if="mode === 'building'"><input v-model.number="item.scale" type="number" min="0.01" max="100" step="0.01" :aria-label="`${item.building} 缩放`" /></td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-if="!complete" class="hint">发布前需覆盖每一栋已登记楼栋，且绑定不能重复。</p>
        <p v-if="nodeConflict" class="alert">同一个模型节点不能绑定多栋楼。请在表格中解除重复绑定。</p>
        <p v-if="dirty" class="hint">当前修改尚未保存。保存成功后才能发布。</p>
      </template>
    </template>
  </section>
</template>

<style scoped>
.scene-editor { padding: var(--space-5); background: var(--color-surface); border: 1px solid var(--color-line-strong); border-radius: var(--radius-md); }
.scene-editor h2, .scene-editor h3 { margin: 0; }
.heading, .binding-heading, .status-row, .actions { display: flex; flex-wrap: wrap; align-items: center; gap: var(--space-3); }
.heading, .binding-heading { justify-content: space-between; }
.heading p, .hint { color: var(--color-ink-3); font-size: var(--text-sm); }
.status-row { margin: var(--space-4) 0; justify-content: space-between; }
.actions { margin: var(--space-4) 0; }
button { min-height: var(--control-h); padding: 7px 12px; border: 1px solid var(--color-line-strong); border-radius: var(--radius-sm); background: var(--color-surface); color: var(--color-ink-2); cursor: pointer; }
button:disabled { opacity: .5; cursor: not-allowed; }
button.publish { color: white; border-color: var(--color-brand); background: var(--color-brand); }
.alert, .notice { padding: 10px 12px; border-radius: var(--radius-sm); }
.alert { color: var(--risk-over); background: color-mix(in srgb, var(--risk-over) 8%, white); }
.notice { color: var(--color-brand-strong); background: var(--color-brand-soft); }
.table-wrap { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; font-size: var(--text-sm); }
th, td { padding: 8px; border-bottom: 1px solid var(--color-line); text-align: left; white-space: nowrap; }
tr.selected { background: var(--color-brand-soft); }
button.row-select { border: 0; background: transparent; color: var(--color-brand-strong); font-weight: 600; }
select, input { width: 94px; min-height: var(--control-h); padding: 5px; border: 1px solid var(--color-line-strong); border-radius: var(--radius-sm); background: var(--color-surface); }
select { width: 190px; }
</style>
