<script setup lang="ts">
import { onBeforeUnmount, onMounted, reactive, ref } from "vue";
import { getSettings, saveSettings, testConnection, type ConnectionSettings, type SettingsDraft, type SettingService } from "../api/settings";

const status = ref<ConnectionSettings | null>(null);
const model = ref("");
const baseUrl = ref("");
const modelKey = ref("");
const mcpToken = ref("");
const urls = reactive({ search: "", chart: "" });
const loading = ref(false);
const loadError = ref("");
const busy = ref<{ service: SettingService; action: "save" | "test" } | null>(null);
const notices = reactive<Partial<Record<SettingService, { ok: boolean; message: string }>>>({});
const controller = new AbortController();
const mcpServices = [{ service: "search", title: "搜索 MCP" }, { service: "chart", title: "图表 MCP" }] as const;

onBeforeUnmount(() => controller.abort());
onMounted(load);

async function load() {
  loading.value = true;
  loadError.value = "";
  try {
    const config = await getSettings(controller.signal);
    if (controller.signal.aborted) return;
    status.value = config;
    model.value = config.deepseek.model;
    baseUrl.value = config.deepseek.base_url ?? "";
    urls.search = config.search.url;
    urls.chart = config.chart.url;
  } catch {
    if (!controller.signal.aborted) loadError.value = "无法读取 API 设置，请检查登录状态后重试。";
  } finally {
    loading.value = false;
  }
}

function draftFor(service: SettingService): SettingsDraft {
  if (service === "deepseek") {
    const cleanedModel = model.value.trim();
    const cleanedBaseUrl = baseUrl.value.trim();
    const key = modelKey.value.trim();
    return {
      deepseek: {
        ...(cleanedModel ? { model: cleanedModel } : {}),
        ...(cleanedBaseUrl ? { base_url: cleanedBaseUrl } : {}),
        ...(key ? { key } : {}),
      },
    };
  }
  const token = mcpToken.value.trim();
  return { [service]: { url: urls[service].trim(), ...(token ? { token } : {}) } };
}

async function run(service: SettingService, action: "save" | "test") {
  if (busy.value || !status.value) return;
  busy.value = { service, action };
  delete notices[service];
  const draft = draftFor(service);
  try {
    if (action === "test") {
      notices[service] = await testConnection(service, draft, controller.signal);
      return;
    }
    const updated = await saveSettings(draft, controller.signal);
    if (controller.signal.aborted) return;
    status.value = updated;
    if (service === "deepseek") {
      model.value = updated.deepseek.model;
      baseUrl.value = updated.deepseek.base_url ?? "";
      modelKey.value = "";
    } else {
      urls[service] = updated[service].url;
      mcpToken.value = "";
    }
    notices[service] = { ok: true, message: "已保存，新请求将使用此配置。" };
  } catch {
    if (!controller.signal.aborted) {
      notices[service] = { ok: false, message: action === "save" ? "保存失败，请检查输入后重试。" : "连接测试失败，请检查配置后重试。" };
    }
  } finally {
    busy.value = null;
  }
}
</script>

<template>
  <section class="settings" aria-label="API 设置">
    <p v-if="loading" role="status">正在读取设置…</p>
    <div v-else-if="loadError" class="load-error">
      <p role="alert">{{ loadError }}</p>
      <button type="button" @click="load">重试</button>
    </div>
    <template v-else-if="status">
      <form class="service" aria-labelledby="deepseek-settings" @submit.prevent="run('deepseek', 'save')">
        <header>
          <h2 id="deepseek-settings">DeepSeek</h2>
          <span class="connection" :class="{ configured: status.deepseek.key_configured }">
            {{ status.deepseek.key_configured ? '密钥已配置' : '密钥未配置' }}
          </span>
        </header>
        <div class="fields">
          <label>模型名称<input v-model="model" type="text" autocomplete="off" :disabled="!!busy" /></label>
          <label>模型接口地址<input v-model="baseUrl" type="url" autocomplete="off" spellcheck="false" placeholder="https://api.deepseek.com" :disabled="!!busy" /></label>
          <label>API Key<input v-model="modelKey" type="password" autocomplete="new-password" :placeholder="status.deepseek.key_configured ? '留空保留当前密钥' : '输入新密钥'" :disabled="!!busy" /></label>
        </div>
        <div class="actions">
          <button type="button" :disabled="!!busy" @click="run('deepseek', 'test')">{{ busy?.service === 'deepseek' && busy.action === 'test' ? '测试中…' : '测试连接' }}</button>
          <button class="primary" type="submit" :disabled="!!busy">{{ busy?.service === 'deepseek' && busy.action === 'save' ? '保存中…' : '保存' }}</button>
        </div>
        <p v-if="notices.deepseek" class="notice" :data-error="!notices.deepseek.ok" role="status">{{ notices.deepseek.message }}</p>
      </form>

      <section class="service shared-token" aria-labelledby="modelscope-settings">
        <h2 id="modelscope-settings">魔搭访问令牌</h2>
        <label><span>搜索和图表共用，保存任一连接时更新</span>
          <input v-model="mcpToken" type="password" autocomplete="new-password" :placeholder="status.search.token_configured || status.chart.token_configured ? '已配置，留空保留当前令牌' : '可选，输入访问令牌'" :disabled="!!busy" />
        </label>
      </section>

      <form v-for="entry in mcpServices" :key="entry.service" class="service" :aria-labelledby="`${entry.service}-settings`" @submit.prevent="run(entry.service, 'save')">
        <header><h2 :id="`${entry.service}-settings`">{{ entry.title }}</h2></header>
        <label>Streamable HTTP 地址<input v-model="urls[entry.service]" type="url" autocomplete="off" spellcheck="false" placeholder="留空使用部署默认地址" :disabled="!!busy" /></label>
        <div class="actions">
          <button type="button" :disabled="!!busy" @click="run(entry.service, 'test')">{{ busy?.service === entry.service && busy.action === 'test' ? '测试中…' : '测试连接' }}</button>
          <button class="primary" type="submit" :disabled="!!busy">{{ busy?.service === entry.service && busy.action === 'save' ? '保存中…' : '保存' }}</button>
        </div>
        <p v-if="notices[entry.service]" class="notice" :data-error="!notices[entry.service]?.ok" role="status">{{ notices[entry.service]?.message }}</p>
      </form>
    </template>
  </section>
</template>

<style scoped>
.settings { display: grid; align-content: start; gap: 12px; flex: 1; overflow: auto; padding: 20px clamp(12px, 3vw, 28px); }
.service { box-sizing: border-box; width: min(100%, 760px); padding: 15px 18px; border: 1px solid var(--color-line); border-radius: var(--radius-md); background: var(--color-surface); }
.service header { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-bottom: 10px; }
.service h2 { margin: 0; font-size: var(--text-base); }
.shared-token h2 { margin-bottom: 10px; }
.fields { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 200px), 1fr)); gap: 12px; }
.service label { display: grid; gap: 5px; font-size: var(--text-sm); color: var(--color-ink-3); }
.service input { box-sizing: border-box; width: 100%; min-width: 0; padding: 8px 10px; border: 1px solid var(--color-line-strong); border-radius: var(--radius-sm); color: var(--color-ink-2); background: var(--color-bg-page); font: inherit; }
.connection { color: var(--color-ink-4); font-size: var(--text-xs); }
.connection.configured { color: var(--risk-ok); }
.actions { display: flex; justify-content: flex-end; flex-wrap: wrap; gap: 8px; margin-top: 12px; }
button { padding: 6px 12px; border: 1px solid var(--color-line-strong); border-radius: var(--radius-sm); color: var(--color-ink-2); background: var(--color-surface); font: inherit; font-size: var(--text-sm); cursor: pointer; }
button:hover { border-color: var(--color-brand); }
button.primary { border-color: var(--color-brand); background: var(--color-brand); color: white; }
button:disabled { opacity: 0.5; cursor: wait; }
.notice { margin: 8px 0 0; color: var(--risk-ok); font-size: var(--text-sm); }
.notice[data-error='true'], .load-error { color: var(--risk-over); }
</style>
