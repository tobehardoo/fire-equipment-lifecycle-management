<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { ROLE_LABELS, isRole } from "@shared/src/role";
import { fetchAudit, fetchScopeDirectory, saveScope, type AuditEntry, type ScopeDirectory } from "../api/enterprise";

const props = defineProps<{ auditOnly?: boolean }>();

const directory = ref<ScopeDirectory>();
const selected = ref<number | "">("");
const restricted = ref(false);
const buildings = ref<string[]>([]);
const scopeMessage = ref("");
const scopeError = ref("");
const scopeBusy = ref(false);
const auditError = ref("");
const auditBusy = ref(false);
const actor = ref<number | "">("");
const action = ref("");
const result = ref("");
const equipmentNo = ref("");
const auditRows = ref<AuditEntry[]>([]);
const auditPage = ref(1);
const pages = ref(0);
const selectedUser = computed(() => directory.value?.users.find((user) => user.id === selected.value));

function selectScope() {
  restricted.value = selectedUser.value?.restricted ?? false;
  buildings.value = [...(selectedUser.value?.buildings ?? [])];
  scopeMessage.value = "";
  scopeError.value = "";
}

async function refreshScopes() { directory.value = await fetchScopeDirectory(); }

async function updateScope() {
  if (selected.value === "" || scopeBusy.value) return;
  scopeBusy.value = true;
  scopeError.value = "";
  scopeMessage.value = "";
  try {
    await saveScope(selected.value, restricted.value, restricted.value ? buildings.value : []);
    await refreshScopes();
    scopeMessage.value = "数据范围已更新。";
  } catch (cause) { scopeError.value = cause instanceof Error ? cause.message : "无法保存数据范围"; }
  finally { scopeBusy.value = false; }
}

async function loadAudit(page = 1) {
  auditBusy.value = true;
  auditError.value = "";
  try {
    const response = await fetchAudit({ current: page, size: 20, userId: actor.value || undefined,
      action: action.value.trim(), equipmentNo: equipmentNo.value.trim(), result: result.value });
    auditRows.value = response.records;
    auditPage.value = response.current;
    pages.value = response.pages;
  } catch (cause) { auditError.value = cause instanceof Error ? cause.message : "无法查询审计记录"; }
  finally { auditBusy.value = false; }
}

function resultLabel(code: string | null) {
  if (code === "ERP 200") return "成功";
  if (!code || code === "PENDING") return "待确认";
  return code;
}

onMounted(() => {
  if (!props.auditOnly) {
    void refreshScopes().catch((cause: unknown) => { scopeError.value = cause instanceof Error ? cause.message : "无法加载业务人员"; });
  }
  void loadAudit();
});
</script>

<template>
  <div class="operations-stack">
    <section v-if="!auditOnly" class="operations-card operations-stack">
      <div><h2>楼栋数据范围</h2><p v-if="directory?.businessIdentityRequired">当前业务查询要求账号已绑定业务人员。</p></div>
      <label>业务人员<select v-model="selected" :disabled="scopeBusy" @change="selectScope">
        <option value="">请选择人员</option>
        <option v-for="user in directory?.users.filter((entry) => entry.role !== 'admin')" :key="user.id" :value="user.id">
          {{ user.realName || user.username }} · {{ isRole(user.role) ? ROLE_LABELS[user.role] : user.role }}
        </option>
      </select></label>
      <form v-if="selectedUser" class="operations-stack" @submit.prevent="updateScope">
        <div class="operations-form">
          <label class="operations-choice"><input v-model="restricted" type="radio" name="data-scope" :value="false" /> 全机构</label>
          <label class="operations-choice"><input v-model="restricted" type="radio" name="data-scope" :value="true" /> 指定楼栋</label>
        </div>
        <div v-if="restricted" class="operations-form">
          <label v-for="building in directory?.buildings" :key="building" class="operations-choice">
            <input v-model="buildings" type="checkbox" :value="building" /> {{ building }}
          </label>
          <p v-if="!directory?.buildings.length">请先为点位维护楼栋。</p>
        </div>
        <div><button class="operations-button operations-primary" :disabled="scopeBusy || (restricted && !buildings.length)">保存数据范围</button></div>
      </form>
      <p v-if="scopeError" class="operations-error" role="alert">{{ scopeError }}</p>
      <p v-if="scopeMessage" class="operations-success" role="status">{{ scopeMessage }}</p>
    </section>
    <section class="operations-card">
      <h2>操作审计</h2>
      <form class="operations-form" @submit.prevent="loadAudit()">
        <label>操作人<select v-model="actor"><option value="">全部</option><option v-for="user in directory?.users" :key="user.id" :value="user.id">{{ user.realName || user.username }}</option></select></label>
        <label>操作<input v-model="action" maxlength="100" placeholder="接口路径或工具名" /></label>
        <label>器材编号<input v-model="equipmentNo" maxlength="50" /></label>
        <label>结果<select v-model="result"><option value="">全部</option><option value="confirmed">成功</option><option value="failed">失败</option><option value="pending">待确认</option></select></label>
        <button class="operations-button" :disabled="auditBusy">查询</button>
      </form>
      <p v-if="auditError" class="operations-error" role="alert">{{ auditError }}</p>
      <div class="operations-table-scroll"><table class="operations-table">
        <thead><tr><th>时间</th><th>操作人</th><th>操作</th><th>器材编号</th><th>审批人</th><th>结果</th><th>Agent 会话</th></tr></thead>
        <tbody><tr v-for="entry in auditRows" :key="entry.id">
          <td>{{ entry.createdAt?.replace('T', ' ') || '—' }}</td><td>{{ entry.actorName || entry.userId || '—' }}</td>
          <td>{{ entry.action }}</td><td>{{ entry.equipmentNo || '—' }}</td><td>{{ entry.approverName || entry.approvedBy || '—' }}</td>
          <td>{{ resultLabel(entry.result) }}</td><td>{{ entry.threadId || '—' }}</td>
        </tr><tr v-if="!auditRows.length && !auditBusy"><td colspan="7" class="operations-empty">没有符合条件的记录</td></tr></tbody>
      </table></div>
      <div v-if="pages > 1" class="operations-form audit-pages">
        <button class="operations-button" :disabled="auditBusy || auditPage <= 1" @click="loadAudit(auditPage - 1)">上一页</button>
        <span>第 {{ auditPage }} / {{ pages }} 页</span>
        <button class="operations-button" :disabled="auditBusy || auditPage >= pages" @click="loadAudit(auditPage + 1)">下一页</button>
      </div>
    </section>
  </div>
</template>

<style scoped>
.audit-pages { margin-top: 12px; align-items: center; }
</style>
