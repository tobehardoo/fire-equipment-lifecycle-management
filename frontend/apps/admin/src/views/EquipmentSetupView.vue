<script setup lang="ts">
import { onMounted, ref } from "vue";
import { commitEquipmentImport, fetchChecklist, importTemplateUrl, previewEquipmentImport, saveChecklist,
  type ImportPreview } from "../api/enterprise";
import { fetchModelOptions, type Option } from "../api/equipment";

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

onMounted(async () => {
  try { models.value = await fetchModelOptions(); }
  catch (cause) { checklistError.value = cause instanceof Error ? cause.message : "无法加载器材型号"; }
});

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
