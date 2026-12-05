<script setup lang="ts">
import { computed, defineAsyncComponent, onMounted, ref } from "vue";
import { fetchSceneModelFile, getSceneModel, listSceneModels, sceneTypes, setSceneModelEnabled, uploadSceneModel,
  type SceneModelAsset, type SceneModelDetail } from "../api/sceneModels";

const SceneModelPreview = defineAsyncComponent(() => import("../components/SceneModelPreview.vue"));
const SceneCompositionEditor = defineAsyncComponent(() => import("../components/SceneCompositionEditor.vue"));

const assets = ref<SceneModelAsset[]>([]);
const types = ref<Array<{ key: string; label: string }>>([]);
const current = ref(1);
const pages = ref(0);
const selectedId = ref<number | null>(null);
const detail = ref<SceneModelDetail | null>(null);
const selected = computed(() => assets.value.find((item) => item.id === selectedId.value) ?? detail.value);
const name = ref("");
const sceneType = ref("");
const file = ref<File | null>(null);
const input = ref<HTMLInputElement | null>(null);
const busy = ref(false);
const listBusy = ref(false);
const error = ref("");
const notice = ref("");

onMounted(async () => {
  try {
    types.value = await sceneTypes();
    sceneType.value = types.value[0]?.key ?? "";
  } catch (cause) { error.value = cause instanceof Error ? cause.message : "无法加载场景类型"; }
  await load();
});

async function load(page = current.value) {
  listBusy.value = true;
  try {
    const result = await listSceneModels(page);
    assets.value = result.records;
    current.value = result.current;
    pages.value = result.pages;
    if (selectedId.value !== null && !assets.value.some((item) => item.id === selectedId.value)) {
      selectedId.value = null;
      detail.value = null;
    }
  } catch (cause) { error.value = cause instanceof Error ? cause.message : "无法加载模型资产"; }
  finally { listBusy.value = false; }
}

function pickFile(event: Event) {
  const chosen = (event.target as HTMLInputElement).files?.[0] ?? null;
  notice.value = "";
  error.value = "";
  if (chosen && (!chosen.name.toLowerCase().endsWith(".glb") || chosen.size === 0 || chosen.size > 16 * 1024 * 1024)) {
    file.value = null;
    error.value = "请选择不超过 16 MiB 的 .glb 文件。";
    if (input.value) input.value.value = "";
  } else file.value = chosen;
}

async function upload() {
  if (busy.value || !file.value || !name.value.trim() || !sceneType.value) return;
  busy.value = true; error.value = ""; notice.value = "";
  try {
    const created = await uploadSceneModel(name.value.trim(), sceneType.value, file.value);
    await load(1);
    selectedId.value = created.id;
    detail.value = created;
    name.value = ""; file.value = null;
    if (input.value) input.value.value = "";
    notice.value = "模型已入库。请预览确认；只有绑定到场景并发布后，大厅才会使用它。";
  } catch (cause) { error.value = cause instanceof Error ? cause.message : "模型上传失败"; }
  finally { busy.value = false; }
}

async function select(asset: SceneModelAsset) {
  selectedId.value = asset.id;
  detail.value = null;
  error.value = "";
  try {
    const loaded = await getSceneModel(asset.id);
    if (selectedId.value === asset.id) detail.value = loaded;
  } catch (cause) { error.value = cause instanceof Error ? cause.message : "无法加载模型节点"; }
}

async function toggle(asset: SceneModelAsset) {
  if (busy.value) return;
  if (asset.enabled && !window.confirm(`停用“${asset.name}”？它将不能用于后续场景发布。`)) return;
  busy.value = true; error.value = ""; notice.value = "";
  try {
    const updated = await setSceneModelEnabled(asset.id, !asset.enabled);
    assets.value = assets.value.map((item) => item.id === updated.id ? {
      ...updated, nodeCount: updated.nodes.length,
    } : item);
    if (selectedId.value === updated.id) detail.value = updated;
    notice.value = updated.enabled ? "模型已启用。" : "模型已停用。";
  } catch (cause) { error.value = cause instanceof Error ? cause.message : "无法更新模型状态"; }
  finally { busy.value = false; }
}

async function download(asset: SceneModelAsset) {
  try {
    const blob = await fetchSceneModelFile(asset.id);
    const url = URL.createObjectURL(blob);
    const link = document.createElement("a");
    link.href = url;
    link.download = asset.originalFilename;
    document.body.appendChild(link);
    link.click();
    link.remove();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
  } catch (cause) { error.value = cause instanceof Error ? cause.message : "模型下载失败"; }
}

const formatSize = (bytes: number) => `${(bytes / 1024 / 1024).toFixed(2)} MB`;
const typeLabel = (key: string) => types.value.find((item) => item.key === key)?.label ?? key;
</script>

<template>
  <div class="model-assets">
    <section class="model-card" aria-labelledby="model-upload-title">
      <h2 id="model-upload-title">导入 GLB 模型</h2>
      <p class="explain">支持自包含的 glTF 2.0 二进制模型，最大 16 MiB。导入不会改变大厅当前场景。</p>
      <form class="upload-form" @submit.prevent="upload">
        <label>模型名称<input v-model="name" required maxlength="120" placeholder="例如：园区主模型" /></label>
        <label>场景类型
          <select v-model="sceneType" required>
            <option v-for="item in types" :key="item.key" :value="item.key">{{ item.label }}</option>
          </select>
        </label>
        <label>GLB 文件<input ref="input" type="file" accept=".glb,model/gltf-binary" required @change="pickFile" /></label>
        <button type="submit" :disabled="busy || !file || !sceneType || !name.trim()">{{ busy ? "正在处理…" : "导入模型" }}</button>
      </form>
    </section>

    <p v-if="error" role="alert" class="model-alert">{{ error }}</p>
    <p v-if="notice" role="status" class="model-notice">{{ notice }}</p>

    <section class="model-card" aria-labelledby="model-list-title">
      <div class="section-heading">
        <h2 id="model-list-title">模型资产</h2>
        <button type="button" :disabled="listBusy" @click="load()">刷新</button>
      </div>
      <p v-if="listBusy" role="status">正在读取模型资产…</p>
      <p v-else-if="!assets.length">尚未导入模型。</p>
      <div v-else class="table-scroll">
        <table>
          <thead><tr><th>名称</th><th>场景类型</th><th>文件</th><th>节点 / 网格</th><th>状态</th><th>导入时间</th><th>操作</th></tr></thead>
          <tbody>
            <tr v-for="asset in assets" :key="asset.id" :class="{ selected: selectedId === asset.id }">
              <td>{{ asset.name }}</td><td>{{ typeLabel(asset.sceneType) }}</td>
              <td>{{ asset.originalFilename }}<small>{{ formatSize(asset.byteLength) }}</small></td>
              <td>{{ asset.nodeCount }} / {{ asset.meshCount }}</td>
              <td>{{ asset.enabled ? "已启用" : "已停用" }}</td>
              <td>{{ asset.createdAt.replace("T", " ").slice(0, 16) }}</td>
              <td class="row-actions">
                <button type="button" @click="select(asset)">预览</button>
                <button type="button" @click="download(asset)">下载</button>
                <button type="button" :disabled="busy" @click="toggle(asset)">{{ asset.enabled ? "停用" : "启用" }}</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="pages > 1" class="pager">
        <button type="button" :disabled="current <= 1 || listBusy" @click="load(current - 1)">上一页</button>
        <span>第 {{ current }} / {{ pages }} 页</span>
        <button type="button" :disabled="current >= pages || listBusy" @click="load(current + 1)">下一页</button>
      </div>
    </section>

    <section class="model-card" aria-labelledby="model-preview-title">
      <h2 id="model-preview-title">模型预览</h2>
      <p v-if="selected" class="explain">{{ selected.name }} · {{ selected.originalFilename }} · SHA-256 {{ selected.sha256 }}</p>
      <SceneModelPreview v-if="selectedId !== null" :asset-id="selectedId" />
      <p v-else class="explain">选择模型以预览。</p>
      <template v-if="detail">
        <h3>节点清单</h3>
        <p class="explain">场景搭建时可按节点索引绑定楼栋；未命名节点也会保留。</p>
        <div class="node-list">
          <span v-for="node in detail.nodes" :key="node.index">#{{ node.index }} {{ node.name || "未命名" }}{{ node.mesh ? " · 网格" : "" }}</span>
        </div>
      </template>
    </section>

    <SceneCompositionEditor :selected-asset="detail" />
  </div>
</template>

<style scoped>
.model-assets { display: grid; gap: var(--space-5); }
.model-card { padding: var(--space-5); background: var(--color-surface); border: 1px solid var(--color-line-strong); border-radius: var(--radius-md); }
.model-card h2 { margin: 0 0 var(--space-3); font-size: var(--text-lg); }
.model-card h3 { margin: var(--space-5) 0 var(--space-2); font-size: var(--text-base); }
.explain { color: var(--color-ink-3); font-size: var(--text-sm); overflow-wrap: anywhere; }
.upload-form { display: flex; flex-wrap: wrap; align-items: end; gap: var(--space-3); }
.upload-form label { display: grid; gap: var(--space-1); min-width: 190px; font-size: var(--text-sm); }
.upload-form input, .upload-form select { min-height: var(--control-h-lg); padding: 6px 8px; border: 1px solid var(--color-line-strong); border-radius: var(--radius-sm); background: var(--color-surface); }
button { padding: 7px 11px; border: 1px solid var(--color-line-strong); border-radius: var(--radius-sm); background: var(--color-surface); color: var(--color-ink-2); cursor: pointer; }
button:disabled { opacity: .5; cursor: not-allowed; }
.upload-form button { background: var(--color-brand); color: white; border-color: var(--color-brand); }
.model-alert, .model-notice { margin: 0; padding: 10px 12px; border-radius: var(--radius-sm); }
.model-alert { color: var(--risk-over); background: color-mix(in srgb, var(--risk-over) 8%, white); }
.model-notice { color: var(--color-brand-strong); background: var(--color-brand-soft); }
.section-heading { display: flex; align-items: center; justify-content: space-between; }
.table-scroll { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; font-size: var(--text-sm); }
th, td { padding: 10px 8px; border-bottom: 1px solid var(--color-line); text-align: left; white-space: nowrap; }
td small { display: block; color: var(--color-ink-3); }
tr.selected { background: var(--color-brand-soft); }
.row-actions { display: flex; gap: 5px; }
.pager { display: flex; justify-content: center; align-items: center; gap: var(--space-3); margin-top: var(--space-4); }
.node-list { display: flex; flex-wrap: wrap; gap: 6px; max-height: 140px; overflow-y: auto; }
.node-list span { padding: 4px 7px; border: 1px solid var(--color-line-strong); border-radius: var(--radius-xs); font-size: var(--text-sm); }
</style>
