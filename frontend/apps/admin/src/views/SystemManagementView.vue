<script setup lang="ts">
import { computed, onMounted, reactive, ref } from "vue";
import AgentSettings from "../../../display/src/agent/components/ApiSettings.vue";
import BusinessAudit from "./BusinessAdministrationView.vue";
import {
  createDictionaryItem, createDictionaryType, managedAccountAudit, managementAudit,
  managementOverview, updateDictionaryItem, updateDictionaryType, updateMenu,
  type AuthAudit, type ManagementAudit, type ManagementOverview,
} from "../api/systemManagement";

type Tab = "menus" | "dictionaries" | "api" | "audit";
const isVbenHost = typeof document !== "undefined" && !!document.getElementById("__vben_main_content");
const tab = ref<Tab>(isVbenHost ? "dictionaries" : "menus");
const tabs: Array<{ key: Tab; label: string }> = [
  ...(isVbenHost ? [] : [{ key: "menus" as const, label: "菜单配置" }]),
  { key: "dictionaries", label: "数据字典" },
  { key: "api", label: "Agent API" },
  { key: "audit", label: "操作审计" },
];

const data = ref<ManagementOverview>();
const audits = ref<ManagementAudit[]>([]);
const accountAudits = ref<AuthAudit[]>([]);
const auditPage = ref(1);
const auditPages = ref(0);
const authAuditPage = ref(1);
const authAuditPages = ref(0);
const auditBusy = ref(false);
const authAuditBusy = ref(false);
const auditError = ref("");
const authAuditError = ref("");
const auditFilter = reactive({ actorId: "", action: "", targetType: "", targetKey: "" });
const authAuditFilter = reactive({ action: "", target_account: "" });

const busy = ref(false);
const error = ref("");
const notice = ref("");

const menuKey = ref("");
const menuDraft = reactive({ label: "", group: "", icon: "", order: 0, enabled: true });
const typeKey = ref("");
const typeDraft = reactive({ key: "", name: "", enabled: true });
const itemId = ref(0);
const itemDraft = reactive({ typeKey: "", key: "", label: "", order: 0, enabled: true });

const selectedMenu = computed(() => data.value?.menus.find((entry) => entry.key === menuKey.value));
const selectedType = computed(() => data.value?.dictionaryTypes.find((entry) => entry.key === typeKey.value));
const selectedItem = computed(() => data.value?.dictionaryItems.find((entry) => entry.id === itemId.value));

async function refresh() {
  data.value = await managementOverview();
}

async function perform(message: string, action: () => Promise<unknown>) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  notice.value = "";
  try {
    await action();
    await refresh();
    notice.value = message;
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : "操作失败，请重试";
  } finally {
    busy.value = false;
  }
}

function selectMenu() {
  const selected = selectedMenu.value;
  Object.assign(
    menuDraft,
    selected
      ? { label: selected.label, group: selected.group, icon: selected.icon, order: selected.order, enabled: selected.enabled }
      : { label: "", group: "", icon: "", order: 0, enabled: true },
  );
}

function selectType() {
  const selected = selectedType.value;
  Object.assign(
    typeDraft,
    selected ? { key: selected.key, name: selected.name, enabled: selected.enabled } : { key: "", name: "", enabled: true },
  );
  itemId.value = 0;
  selectItem();
  itemDraft.typeKey = typeKey.value;
}

function selectItem() {
  const selected = selectedItem.value;
  Object.assign(
    itemDraft,
    selected
      ? { typeKey: selected.typeKey, key: selected.key, label: selected.label, order: selected.order, enabled: selected.enabled }
      : { typeKey: typeKey.value, key: "", label: "", order: 0, enabled: true },
  );
}

async function saveType() {
  await perform("字典类型已保存。", async () => {
    const payload = { name: typeDraft.name, enabled: typeDraft.enabled };
    if (typeKey.value) await updateDictionaryType(typeKey.value, payload);
    else {
      await createDictionaryType({ key: typeDraft.key, ...payload });
      typeKey.value = typeDraft.key;
    }
  });
}

async function saveItem() {
  await perform("字典项已保存。", async () => {
    const payload = { label: itemDraft.label, order: itemDraft.order, enabled: itemDraft.enabled };
    if (itemId.value) await updateDictionaryItem(itemId.value, payload);
    else itemId.value = await createDictionaryItem({ typeKey: itemDraft.typeKey, key: itemDraft.key, ...payload });
  });
}

async function loadManagementAudit(page = 1) {
  if (auditBusy.value) return;
  auditBusy.value = true;
  auditError.value = "";
  try {
    const history = await managementAudit({
      current: page,
      size: 20,
      actorId: auditFilter.actorId ? Number(auditFilter.actorId) : undefined,
      action: auditFilter.action.trim(),
      targetType: auditFilter.targetType.trim(),
      targetKey: auditFilter.targetKey.trim(),
    });
    audits.value = history.records;
    auditPage.value = history.current;
    auditPages.value = history.pages;
  } catch (cause) {
    auditError.value = cause instanceof Error ? cause.message : "无法加载系统管理审计";
  } finally {
    auditBusy.value = false;
  }
}

async function loadAuthAudit(page = 1) {
  if (authAuditBusy.value) return;
  authAuditBusy.value = true;
  authAuditError.value = "";
  try {
    const history = await managedAccountAudit({
      current: page,
      size: 20,
      action: authAuditFilter.action.trim(),
      target_account: authAuditFilter.target_account.trim(),
    });
    accountAudits.value = history.records;
    authAuditPage.value = history.current;
    authAuditPages.value = history.pages;
  } catch (cause) {
    authAuditError.value = cause instanceof Error ? cause.message : "无法加载认证审计";
  } finally {
    authAuditBusy.value = false;
  }
}

function openAudit() {
  void loadManagementAudit();
  void loadAuthAudit();
}

onMounted(async () => {
  try {
    await refresh();
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : "无法加载系统配置数据";
  }
});
</script>

<template>
  <div class="operations-stack system-management">
    <nav class="management-tabs" aria-label="系统配置与审计模块">
      <button
        v-for="entry in tabs"
        :key="entry.key"
        type="button"
        :class="{ active: tab === entry.key }"
        @click="tab = entry.key; error = ''; notice = ''; if (entry.key === 'audit') openAudit()"
      >
        {{ entry.label }}
      </button>
    </nav>

    <p v-if="error" class="operations-error" role="alert">{{ error }}</p>
    <p v-if="notice" class="operations-success" role="status">{{ notice }}</p>

    <section v-if="tab === 'menus'" class="operations-card operations-stack">
      <h2>已注册页面的导航配置</h2>
      <p>菜单仅控制显示与排序，服务端动作权限仍独立生效。部门、角色、人员请在左侧「组织与系统管理」对应菜单中管理。</p>
      <label>
        页面
        <select v-model="menuKey" @change="selectMenu">
          <option value="">请选择</option>
          <option v-for="menu in data?.menus" :key="menu.key" :value="menu.key">
            {{ menu.label }} · {{ menu.key }}
          </option>
        </select>
      </label>
      <form
        v-if="selectedMenu"
        class="operations-form"
        @submit.prevent="perform('菜单已保存。', () => updateMenu(menuKey, menuDraft))"
      >
        <label>名称<input v-model="menuDraft.label" required maxlength="80" /></label>
        <label>分组<input v-model="menuDraft.group" required maxlength="40" /></label>
        <label>图标标识<input v-model="menuDraft.icon" maxlength="40" /></label>
        <label>顺序<input v-model.number="menuDraft.order" type="number" min="0" max="10000" /></label>
        <label class="operations-choice"><input v-model="menuDraft.enabled" type="checkbox" /> 显示</label>
        <button class="operations-button operations-primary" :disabled="busy">保存菜单</button>
      </form>
    </section>

    <section v-else-if="tab === 'dictionaries'" class="operations-card operations-stack">
      <h2>业务字典</h2>
      <label>
        字典类型
        <select v-model="typeKey" @change="selectType">
          <option value="">新增类型</option>
          <option v-for="entry in data?.dictionaryTypes" :key="entry.key" :value="entry.key">
            {{ entry.name }}
          </option>
        </select>
      </label>
      <form class="operations-form" @submit.prevent="saveType">
        <label>类型编码<input v-model="typeDraft.key" required :disabled="!!typeKey" maxlength="60" /></label>
        <label>名称<input v-model="typeDraft.name" required maxlength="80" /></label>
        <label class="operations-choice"><input v-model="typeDraft.enabled" type="checkbox" /> 启用</label>
        <button class="operations-button operations-primary" :disabled="busy">保存类型</button>
      </form>
      <template v-if="selectedType">
        <h3>字典项列表</h3>
        <div class="operations-table-wrap">
          <table>
            <thead>
              <tr>
                <th>项编码</th>
                <th>显示名称</th>
                <th>顺序</th>
                <th>状态</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="entry in data?.dictionaryItems.filter((item) => item.typeKey === typeKey)"
                :key="entry.id"
              >
                <td><code>{{ entry.key }}</code></td>
                <td>{{ entry.label }}</td>
                <td>{{ entry.order }}</td>
                <td>{{ entry.enabled ? "启用" : "停用" }}</td>
                <td>
                  <button
                    class="operations-button"
                    type="button"
                    @click="itemId = entry.id; selectItem()"
                  >
                    编辑
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <label>
          选择字典项
          <select v-model.number="itemId" @change="selectItem">
            <option :value="0">新增项</option>
            <option
              v-for="entry in data?.dictionaryItems.filter((item) => item.typeKey === typeKey)"
              :key="entry.id"
              :value="entry.id"
            >
              {{ entry.label }} · {{ entry.key }}
            </option>
          </select>
        </label>
        <form class="operations-form" @submit.prevent="saveItem">
          <label>项编码<input v-model="itemDraft.key" required :disabled="!!itemId" maxlength="60" /></label>
          <label>显示名称<input v-model="itemDraft.label" required maxlength="100" /></label>
          <label>顺序<input v-model.number="itemDraft.order" type="number" min="0" max="10000" /></label>
          <label class="operations-choice"><input v-model="itemDraft.enabled" type="checkbox" /> 启用</label>
          <button class="operations-button operations-primary" :disabled="busy">保存字典项</button>
        </form>
      </template>
    </section>

    <section v-else-if="tab === 'api'" class="operations-card">
      <h2>Agent API 连接</h2>
      <AgentSettings />
    </section>

    <template v-else-if="tab === 'audit'">
      <section class="operations-card operations-stack">
        <h2>系统管理审计</h2>
        <form class="operations-form" @submit.prevent="loadManagementAudit()">
          <label>
            操作人
            <select v-model="auditFilter.actorId">
              <option value="">全部</option>
              <option v-for="user in data?.users" :key="user.id" :value="user.id">
                {{ user.realName }} · {{ user.username }}
              </option>
            </select>
          </label>
          <label>操作<input v-model="auditFilter.action" maxlength="60" placeholder="如 update" /></label>
          <label>对象类型<input v-model="auditFilter.targetType" maxlength="60" placeholder="如 role" /></label>
          <label>对象编码<input v-model="auditFilter.targetKey" maxlength="100" /></label>
          <button class="operations-button" :disabled="auditBusy">查询</button>
        </form>
        <p v-if="auditError" class="operations-error" role="alert">{{ auditError }}</p>
        <div class="operations-table-scroll">
          <table class="operations-table">
            <thead>
              <tr><th>时间</th><th>操作人</th><th>操作</th><th>对象</th><th>原值</th><th>新值</th></tr>
            </thead>
            <tbody>
              <tr v-for="row in audits" :key="row.id">
                <td>{{ row.changedAt?.replace('T', ' ') }}</td>
                <td>{{ row.actorName }}</td>
                <td>{{ row.action }}</td>
                <td>{{ row.targetType }} {{ row.targetKey }}</td>
                <td><details><summary>查看</summary><pre>{{ row.beforeJson }}</pre></details></td>
                <td><details><summary>查看</summary><pre>{{ row.afterJson }}</pre></details></td>
              </tr>
              <tr v-if="!audits.length && !auditBusy"><td colspan="6">没有符合条件的记录</td></tr>
            </tbody>
          </table>
        </div>
        <div v-if="auditPages > 1" class="audit-pages">
          <button type="button" class="operations-button" :disabled="auditBusy || auditPage <= 1" @click="loadManagementAudit(auditPage - 1)">上一页</button>
          <span>第 {{ auditPage }} / {{ auditPages }} 页</span>
          <button type="button" class="operations-button" :disabled="auditBusy || auditPage >= auditPages" @click="loadManagementAudit(auditPage + 1)">下一页</button>
        </div>
      </section>

      <section class="operations-card operations-stack">
        <h2>认证账号与 Agent 设置审计</h2>
        <form class="operations-form" @submit.prevent="loadAuthAudit()">
          <label>操作<input v-model="authAuditFilter.action" maxlength="100" placeholder="如 agent_settings" /></label>
          <label>目标账号<input v-model="authAuditFilter.target_account" maxlength="100" /></label>
          <button class="operations-button" :disabled="authAuditBusy">查询</button>
        </form>
        <p v-if="authAuditError" class="operations-error" role="alert">{{ authAuditError }}</p>
        <div class="operations-table-scroll">
          <table class="operations-table">
            <thead>
              <tr><th>时间</th><th>操作人</th><th>操作</th><th>对象</th><th>更改字段</th></tr>
            </thead>
            <tbody>
              <tr v-for="row in accountAudits" :key="row.id">
                <td>{{ row.changed_at?.replace('T', ' ') }}</td>
                <td>{{ row.actor_user_id }}</td>
                <td>{{ row.action }}</td>
                <td>{{ row.target_account }}</td>
                <td>{{ row.details_json?.fields?.join('、') || '—' }}</td>
              </tr>
              <tr v-if="!accountAudits.length && !authAuditBusy"><td colspan="5">没有符合条件的记录</td></tr>
            </tbody>
          </table>
        </div>
        <div v-if="authAuditPages > 1" class="audit-pages">
          <button type="button" class="operations-button" :disabled="authAuditBusy || authAuditPage <= 1" @click="loadAuthAudit(authAuditPage - 1)">上一页</button>
          <span>第 {{ authAuditPage }} / {{ authAuditPages }} 页</span>
          <button type="button" class="operations-button" :disabled="authAuditBusy || authAuditPage >= authAuditPages" @click="loadAuthAudit(authAuditPage + 1)">下一页</button>
        </div>
      </section>

      <BusinessAudit audit-only />
    </template>
  </div>
</template>

<style scoped>
.management-tabs {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 4px;
  padding: 4px;
  border-radius: 10px;
  background: var(--vben-bg-surface, #ffffff);
  border: 1px solid var(--vben-border-soft, #eef0f4);
  box-shadow: var(--vben-shadow-card);
  justify-self: start;
}
.management-tabs button {
  padding: 7px 14px;
  border: none;
  border-radius: 7px;
  background: transparent;
  color: var(--vben-ink-2, #3f3f46);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition: all 140ms ease;
}
.management-tabs button:hover {
  color: var(--vben-ink-1, #18181b);
  background: var(--vben-bg-subtle, #f8fafc);
}
.management-tabs button.active {
  color: var(--vben-primary, #1677ff);
  background: var(--vben-primary-soft, #e6f4ff);
  font-weight: 600;
}
.audit-pages { display: flex; align-items: center; gap: 12px; }
.system-management form { align-items: end; }
.system-management pre { max-width: 350px; white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
