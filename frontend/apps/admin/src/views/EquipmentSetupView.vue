<script setup lang="ts">
import { onMounted, reactive, ref } from "vue";
import { commitEquipmentImport, fetchChecklist, importTemplateUrl, previewEquipmentImport, saveChecklist,
  type ImportPreview } from "../api/enterprise";
import { fetchModelCatalog, fetchModelCategories, fetchModelOptions, saveEquipmentModel,
  type EquipmentModelRecord, type Option } from "../api/equipment";

const file = ref<File | null>(null);
const preview = ref<ImportPreview | null>(null);
const busy = ref(false);
const importError = ref("");
const importSuccess = ref("");
const models = ref<Option[]>([]);
const model = ref<number | "">("");
const checklistModel = ref<number>();
const checklist = ref("");
const checklistError = ref("");
const checklistSuccess = ref("");
const checklistBusy = ref(false);
const catalog = ref<EquipmentModelRecord[]>([]);
const catalogPage = ref(1);
const catalogPages = ref(0);
const catalogKeyword = ref("");
const catalogBusy = ref(false);
const catalogError = ref("");
const catalogNotice = ref("");
const categories = ref<Array<{ key: string; label: string }>>([]);
const editingModelId = ref<number>();
const modelDraft = reactive({ modelCode: "", name: "", category: "", specification: "", unit: "台",
  purchasePrice: 0, inspectionCycleDays: 365, maintenanceCycleDays: "" as number | "",
  serviceLifeYears: 10, requiresPressureTest: false, description: "" });

onMounted(async () => {
  try { models.value = await fetchModelOptions(); }
  catch (cause) { checklistError.value = cause instanceof Error ? cause.message : "无法加载器材型号"; }
  void loadCatalog();
  try { categories.value = await fetchModelCategories(); }
  catch (cause) { catalogError.value = cause instanceof Error ? cause.message : "无法加载型号类别"; }
});

async function loadCatalog(page = 1) {
  catalogBusy.value = true;
  catalogError.value = "";
  try {
    const result = await fetchModelCatalog(page, catalogKeyword.value.trim());
    catalog.value = result.records;
    catalogPage.value = result.current;
    catalogPages.value = result.pages;
  } catch (cause) { catalogError.value = cause instanceof Error ? cause.message : "无法加载器材型号"; }
  finally { catalogBusy.value = false; }
}

function newModel() {
  editingModelId.value = undefined;
  Object.assign(modelDraft, { modelCode: "", name: "", category: "", specification: "", unit: "台",
    purchasePrice: 0, inspectionCycleDays: 365, maintenanceCycleDays: "", serviceLifeYears: 10,
    requiresPressureTest: false, description: "" });
  catalogNotice.value = "";
}

function editModel(entry: EquipmentModelRecord) {
  editingModelId.value = entry.id;
  Object.assign(modelDraft, { modelCode: entry.modelCode, name: entry.name, category: entry.category ?? "",
    specification: entry.specification ?? "", unit: entry.unit ?? "台", purchasePrice: entry.purchasePrice ?? 0,
    inspectionCycleDays: entry.inspectionCycleDays, maintenanceCycleDays: entry.maintenanceCycleDays ?? "",
    serviceLifeYears: entry.serviceLifeYears, requiresPressureTest: entry.requiresPressureTest === 1,
    description: entry.description ?? "" });
  catalogNotice.value = "";
}

async function saveModel() {
  if (catalogBusy.value) return;
  catalogBusy.value = true; catalogError.value = ""; catalogNotice.value = "";
  try {
    await saveEquipmentModel({ modelCode: modelDraft.modelCode.trim(), name: modelDraft.name.trim(),
      category: modelDraft.category, specification: modelDraft.specification.trim(), unit: modelDraft.unit.trim(),
      purchasePrice: Number(modelDraft.purchasePrice), inspectionCycleDays: Number(modelDraft.inspectionCycleDays),
      maintenanceCycleDays: modelDraft.maintenanceCycleDays === "" ? null : Number(modelDraft.maintenanceCycleDays),
      serviceLifeYears: Number(modelDraft.serviceLifeYears), requiresPressureTest: modelDraft.requiresPressureTest ? 1 : 0,
      description: modelDraft.description.trim() }, editingModelId.value);
    catalogNotice.value = "器材型号已保存。类别选项来自启用字典，周期变更会影响后续到期计算。";
    try {
      models.value = await fetchModelOptions();
      const result = await fetchModelCatalog(catalogPage.value, catalogKeyword.value.trim());
      catalog.value = result.records; catalogPage.value = result.current; catalogPages.value = result.pages;
    } catch (cause) {
      catalogError.value = `保存成功，但列表刷新失败：${cause instanceof Error ? cause.message : "请重新查询"}`;
    }
  } catch (cause) { catalogError.value = cause instanceof Error ? cause.message : "无法保存器材型号"; }
  finally { catalogBusy.value = false; }
}

function pickFile(event: Event) {
  const input = event.currentTarget as HTMLInputElement;
  file.value = input.files?.[0] ?? null;
  preview.value = null;
  importSuccess.value = "";
  importError.value = "";
  if (file.value && (!file.value.name.toLowerCase().endsWith(".xlsx") || file.value.size > 2 * 1024 * 1024)) {
    importError.value = "请选择 2 MB 以内的 .xlsx 文件。";
    input.value = "";
    file.value = null;
  }
}

async function processFile(commit = false) {
  const selected = file.value;
  if (!selected || busy.value) return;
  busy.value = true;
  importError.value = "";
  importSuccess.value = "";
  try {
    if (commit) {
      const result = await commitEquipmentImport(selected);
      importSuccess.value = `已导入 ${result.imported} 台器材。`;
      file.value = null;
      preview.value = null;
      const inputEl = document.querySelector<HTMLInputElement>('.setup-page input[type="file"]');
      if (inputEl) inputEl.value = "";
    } else {
      preview.value = await previewEquipmentImport(selected);
    }
  } catch (cause) {
    importError.value = cause instanceof Error ? cause.message : "处理文件失败";
    preview.value = null;
  } finally { busy.value = false; }
}

async function openChecklist() {
  const selected = model.value;
  checklistModel.value = undefined;
  checklist.value = "";
  checklistError.value = "";
  checklistSuccess.value = "";
  if (selected === "") return;
  checklistBusy.value = true;
  try {
    checklist.value = (await fetchChecklist(selected)).join("\n");
    checklistModel.value = selected;
  } catch (cause) { checklistError.value = cause instanceof Error ? cause.message : "无法加载检查项"; }
  finally { checklistBusy.value = false; }
}

async function updateChecklist() {
  if (checklistModel.value === undefined || checklistBusy.value) return;
  checklistBusy.value = true;
  checklistError.value = "";
  checklistSuccess.value = "";
  try {
    const labels = checklist.value.split("\n").map((line) => line.trim()).filter(Boolean);
    await saveChecklist(checklistModel.value, labels);
    checklistSuccess.value = "检查项已更新，将用于后续扫码巡检。";
  } catch (cause) { checklistError.value = cause instanceof Error ? cause.message : "保存检查项失败"; }
  finally { checklistBusy.value = false; }
}
</script>

<template>
  <div class="operations-stack">
    <section class="operations-card operations-stack">
      <h2>器材型号</h2>
      <p>类别来自系统管理的“器材型号类别”启用项。类别对应现有配备和到期规则；停用后不再供新型号选择。</p>
      <form class="operations-form" @submit.prevent="loadCatalog()"><label>型号编码或名称<input v-model="catalogKeyword" maxlength="100" /></label><button class="operations-button" :disabled="catalogBusy">查询</button><button type="button" class="operations-button" @click="newModel">新增型号</button></form>
      <div class="operations-table-scroll"><table class="operations-table"><thead><tr><th>型号编码</th><th>名称</th><th>类别</th><th>检验周期</th><th>使用年限</th><th>操作</th></tr></thead><tbody>
        <tr v-for="entry in catalog" :key="entry.id"><td>{{ entry.modelCode }}</td><td>{{ entry.name }}</td><td>{{ categories.find((item) => item.key === entry.category)?.label || entry.category || '—' }}</td><td>{{ entry.inspectionCycleDays }} 天</td><td>{{ entry.serviceLifeYears }} 年</td><td><button type="button" class="operations-button" @click="editModel(entry)">编辑</button></td></tr>
        <tr v-if="!catalog.length && !catalogBusy"><td colspan="6">没有符合条件的型号</td></tr>
      </tbody></table></div>
      <div v-if="catalogPages > 1" class="catalog-pages"><button type="button" class="operations-button" :disabled="catalogBusy || catalogPage <= 1" @click="loadCatalog(catalogPage - 1)">上一页</button><span>第 {{ catalogPage }} / {{ catalogPages }} 页</span><button type="button" class="operations-button" :disabled="catalogBusy || catalogPage >= catalogPages" @click="loadCatalog(catalogPage + 1)">下一页</button></div>
      <form class="operations-stack" @submit.prevent="saveModel">
        <h3>{{ editingModelId ? '编辑型号' : '新增型号' }}</h3>
        <div class="operations-form">
          <label>型号编码<input v-model="modelDraft.modelCode" required maxlength="50" /></label>
          <label>型号名称<input v-model="modelDraft.name" required maxlength="100" /></label>
          <label>类别<select v-model="modelDraft.category" required><option value="">请选择启用类别</option><option v-for="entry in categories" :key="entry.key" :value="entry.key">{{ entry.label }}</option><option v-if="modelDraft.category && !categories.some((entry) => entry.key === modelDraft.category)" :value="modelDraft.category">{{ modelDraft.category }}（已停用）</option></select></label>
          <label>规格<input v-model="modelDraft.specification" maxlength="200" /></label>
          <label>单位<input v-model="modelDraft.unit" required maxlength="20" /></label>
          <label>参考单价<input v-model.number="modelDraft.purchasePrice" type="number" min="0" max="99999999" step="0.01" required /></label>
          <label>检验周期（天；0 为免检）<input v-model.number="modelDraft.inspectionCycleDays" type="number" min="0" max="36500" required /></label>
          <label>定期维保间隔（天；留空为无需）<input v-model.number="modelDraft.maintenanceCycleDays" type="number" min="1" max="36500" /></label>
          <label>使用年限（年）<input v-model.number="modelDraft.serviceLifeYears" type="number" min="1" max="100" required /></label>
          <label class="operations-choice"><input v-model="modelDraft.requiresPressureTest" type="checkbox" /> 需试压</label>
        </div>
        <label>说明<textarea v-model="modelDraft.description" rows="2" /></label>
        <div><button class="operations-button operations-primary" :disabled="catalogBusy || !categories.length">保存型号</button></div>
      </form>
      <p v-if="catalogError" class="operations-error" role="alert">{{ catalogError }}</p>
      <p v-if="catalogNotice" class="operations-success" role="status">{{ catalogNotice }}</p>
    </section>
    <section class="operations-card">
      <h2>导入现有器材</h2>
      <p>每行一台器材。型号和点位使用系统编码。填写点位会导入为在用，系统将当日列为首次待核验日期。</p>
      <form class="operations-form" @submit.prevent="processFile()">
        <a class="operations-button" :href="importTemplateUrl">下载 Excel 模板</a>
        <label>器材台账文件<input type="file" accept=".xlsx" :disabled="busy" @change="pickFile" /></label>
        <button class="operations-button" :disabled="!file || busy">校验并预览</button>
        <button v-if="preview && !preview.invalid" type="button" class="operations-button operations-primary"
          :disabled="busy" @click="processFile(true)">导入 {{ preview.valid }} 台</button>
      </form>
      <p v-if="importError" class="operations-error" role="alert">{{ importError }}</p>
      <p v-if="importSuccess" class="operations-success" role="status">{{ importSuccess }} <RouterLink class="operations-link" to="/equipment">查看台账</RouterLink></p>
      <template v-if="preview">
        <p role="status">{{ preview.valid }} 行可导入，{{ preview.invalid }} 行需修正</p>
        <div class="operations-table-scroll"><table class="operations-table">
          <thead><tr><th>表格行</th><th>器材编号</th><th>型号编码</th><th>点位编码</th><th>生产日期</th><th>校验结果</th></tr></thead>
          <tbody><tr v-for="row in preview.rows" :key="row.row">
            <td>{{ row.row }}</td><td>{{ row.equipmentNo || '—' }}</td><td>{{ row.modelCode || '—' }}</td>
            <td>{{ row.locationCode || '—' }}</td><td>{{ row.producedAt || '—' }}</td><td>{{ row.errors.join('、') || '通过' }}</td>
          </tr></tbody>
        </table></div>
      </template>
    </section>
    <section class="operations-card operations-stack">
      <h2>型号巡检检查项</h2>
      <label>器材型号
        <select v-model="model" :disabled="checklistBusy" @change="openChecklist">
          <option value="">请选择型号</option><option v-for="option in models" :key="option.id" :value="option.id">{{ option.name }}</option>
        </select>
      </label>
      <form v-if="checklistModel !== undefined" class="operations-stack" @submit.prevent="updateChecklist">
        <label>检查项，每行一项<textarea v-model="checklist" rows="5" required /></label>
        <div><button class="operations-button operations-primary" :disabled="checklistBusy">保存检查项</button></div>
      </form>
      <p v-if="checklistError" class="operations-error" role="alert">{{ checklistError }}</p>
      <p v-if="checklistSuccess" class="operations-success" role="status">{{ checklistSuccess }}</p>
    </section>
  </div>
</template>

<style scoped>
.catalog-pages { display: flex; align-items: center; gap: 12px; }
</style>
