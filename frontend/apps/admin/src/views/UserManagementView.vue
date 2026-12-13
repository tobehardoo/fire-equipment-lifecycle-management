<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import {
  bindAuthAccount, createAuthAccount, createManagedUser, managedAccounts,
  managementOverview, managementSources, replaceAssignments, resetAuthPassword,
  updateManagedUser,
  type AuthAccount, type GrantSource, type ManagedUser, type ManagementOverview,
} from "../api/systemManagement";

const route = useRoute();
const router = useRouter();

const data = ref<ManagementOverview>();
const accounts = ref<AuthAccount[]>([]);
const accountsReady = ref(false);
const accountError = ref("");
const sources = ref<GrantSource[]>([]);

const loading = ref(false);
const saving = ref(false);
const error = ref("");
const notice = ref("");

const keyword = ref("");
const filterDepartmentId = ref<number | undefined>(undefined);
const filterRoleKey = ref<string | undefined>(undefined);

const drawerOpen = ref(false);
const editingUser = ref<ManagedUser | null>(null);
const userDraft = reactive({ username: "", realName: "", enabled: false });
const assignmentDraft = ref<Array<{ roleKey: string; departmentId: number | null }>>([]);
const accountDraft = reactive({ account: "", password: "", resetPassword: "", bindExisting: false });

const departmentNameMap = computed(() =>
  new Map((data.value?.departments ?? []).map((d) => [d.id, d.name])),
);
const roleMap = computed(() =>
  new Map((data.value?.roles ?? []).map((r) => [r.key, r])),
);
const accountMap = computed(() =>
  new Map(accounts.value.map((a) => [a.business_user_id, a.account])),
);

const editingAccount = computed(() =>
  editingUser.value ? accountMap.value.get(editingUser.value.id) : undefined,
);

const rows = computed(() => {
  const q = keyword.value.trim().toLowerCase();
  return (data.value?.users ?? []).filter((user) => {
    if (q && !user.username.toLowerCase().includes(q) && !user.realName.toLowerCase().includes(q)) {
      return false;
    }
    if (filterDepartmentId.value != null) {
      if (!user.assignments.some((a) => a.departmentId === filterDepartmentId.value)) return false;
    }
    if (filterRoleKey.value) {
      if (!user.assignments.some((a) => a.roleKey === filterRoleKey.value)) return false;
    }
    return true;
  });
});

const columns = [
  { title: "姓名", dataIndex: "realName", key: "realName", width: 130 },
  { title: "业务用户名", dataIndex: "username", key: "username", width: 130 },
  { title: "状态", dataIndex: "enabled", key: "enabled", width: 88 },
  { title: "部门与角色任职", key: "assignments", width: 280 },
  { title: "认证登录账号", key: "authAccount", width: 150 },
  { title: "操作", key: "actions", width: 120 },
];

function syncFiltersFromRoute() {
  const deptParam = route.query.departmentId;
  const parsedDept = typeof deptParam === "string" && /^\d+$/.test(deptParam) ? Number(deptParam) : undefined;
  filterDepartmentId.value = parsedDept;
  filterRoleKey.value = typeof route.query.roleKey === "string" && route.query.roleKey ? route.query.roleKey : undefined;
}

function pushFilterQuery() {
  const query: Record<string, string> = {};
  if (filterDepartmentId.value != null) query.departmentId = String(filterDepartmentId.value);
  if (filterRoleKey.value) query.roleKey = filterRoleKey.value;
  void router.replace({ path: "/org-users", query });
}

function clearFilters() {
  keyword.value = "";
  filterDepartmentId.value = undefined;
  filterRoleKey.value = undefined;
  pushFilterQuery();
}

async function refresh() {
  loading.value = true;
  error.value = "";
  try {
    data.value = await managementOverview();
    try {
      accounts.value = await managedAccounts();
      accountsReady.value = true;
      accountError.value = "";
    } catch (cause) {
      accountsReady.value = false;
      accountError.value = cause instanceof Error ? cause.message : "认证账号服务不可用";
    }
    if (editingUser.value) {
      const updated = data.value.users.find((u) => u.id === editingUser.value!.id) ?? null;
      editingUser.value = updated;
      if (updated) {
        sources.value = await managementSources(updated.id);
      }
    }
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : "无法加载人员数据";
  } finally {
    loading.value = false;
  }
}

function openCreate() {
  editingUser.value = null;
  Object.assign(userDraft, { username: "", realName: "", enabled: false });
  assignmentDraft.value = [];
  sources.value = [];
  Object.assign(accountDraft, { account: "", password: "", resetPassword: "", bindExisting: false });
  error.value = "";
  notice.value = "";
  drawerOpen.value = true;
}

async function openEdit(user: ManagedUser) {
  editingUser.value = user;
  Object.assign(userDraft, { username: user.username, realName: user.realName, enabled: user.enabled });
  assignmentDraft.value = user.assignments.map((a) => ({
    roleKey: a.roleKey,
    departmentId: a.departmentId,
  }));
  Object.assign(accountDraft, { account: "", password: "", resetPassword: "", bindExisting: false });
  error.value = "";
  notice.value = "";
  drawerOpen.value = true;
  try {
    sources.value = await managementSources(user.id);
  } catch {
    sources.value = [];
  }
}

function isPlatformRole(roleKey: string) {
  return roleMap.value.get(roleKey)?.platform === true;
}

function addAssignment() {
  const defaultRole = data.value?.roles.find((r) => !r.platform && r.enabled) ?? data.value?.roles[0];
  const defaultDept = data.value?.departments.find((d) => d.enabled) ?? data.value?.departments[0];
  assignmentDraft.value.push({
    roleKey: defaultRole?.key ?? "",
    departmentId: defaultRole?.platform ? null : (defaultDept?.id ?? null),
  });
}

function onRoleChange(row: { roleKey: string; departmentId: number | null }) {
  if (isPlatformRole(row.roleKey)) row.departmentId = null;
}

async function runAction(message: string, action: () => Promise<unknown>) {
  if (saving.value) return;
  saving.value = true;
  error.value = "";
  notice.value = "";
  try {
    await action();
    await refresh();
    notice.value = message;
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : "操作失败，请重试";
  } finally {
    saving.value = false;
  }
}

async function saveUserProfile() {
  if (!userDraft.realName.trim()) {
    error.value = "请输入姓名";
    return;
  }
  if (!editingUser.value && !userDraft.username.trim()) {
    error.value = "请输入业务用户名";
    return;
  }
  if (editingUser.value) {
    await runAction("人员信息已更新", () =>
      updateManagedUser(editingUser.value!.id, {
        realName: userDraft.realName.trim(),
        enabled: userDraft.enabled,
      }),
    );
  } else {
    await runAction("新业务人员已创建（默认停用，请配置任职与账号后启用）", async () => {
      const createdId = await createManagedUser({
        username: userDraft.username.trim(),
        realName: userDraft.realName.trim(),
      });
      await refresh();
      const created = data.value?.users.find((u) => u.id === createdId);
      if (created) await openEdit(created);
    });
  }
}

async function saveAssignments() {
  if (!editingUser.value) return;
  const payload = assignmentDraft.value.map((a) => ({
    roleKey: a.roleKey,
    departmentId: isPlatformRole(a.roleKey) ? null : a.departmentId,
  }));
  await runAction("部门与角色任职已保存", () => replaceAssignments(editingUser.value!.id, payload));
}

async function saveAuthAccount() {
  if (!editingUser.value) return;
  if (accountDraft.bindExisting) {
    await runAction("认证账号已绑定", () => bindAuthAccount(accountDraft.account.trim(), editingUser.value!.username));
  } else {
    await runAction("认证账号已创建并绑定", () =>
      createAuthAccount(accountDraft.account.trim(), editingUser.value!.username, accountDraft.password),
    );
  }
  accountDraft.account = "";
  accountDraft.password = "";
}

async function resetPassword() {
  if (!editingUser.value) return;
  const pwd = accountDraft.resetPassword;
  if (pwd.length < 8 || pwd.length > 64) {
    error.value = "新密码长度须为 8–64 位";
    return;
  }
  await runAction("认证密码已重置，旧会话已失效", () =>
    resetAuthPassword(editingUser.value!.id, pwd),
  );
  accountDraft.resetPassword = "";
}

watch(() => route.query, syncFiltersFromRoute);

onMounted(() => {
  syncFiltersFromRoute();
  void refresh();
});
</script>

<template>
  <div class="org-page">
    <div class="org-toolbar">
      <div class="org-filters">
        <a-input-search
          v-model:value="keyword"
          placeholder="搜索姓名或用户名"
          allow-clear
          style="width: 210px"
        />
        <a-select
          v-model:value="filterDepartmentId"
          placeholder="按部门筛选"
          allow-clear
          style="width: 180px"
          @change="pushFilterQuery"
        >
          <a-select-option v-for="dept in data?.departments" :key="dept.id" :value="dept.id">
            {{ dept.name }}
          </a-select-option>
        </a-select>
        <a-select
          v-model:value="filterRoleKey"
          placeholder="按角色筛选"
          allow-clear
          style="width: 160px"
          @change="pushFilterQuery"
        >
          <a-select-option v-for="role in data?.roles" :key="role.key" :value="role.key">
            {{ role.name }}
          </a-select-option>
        </a-select>
        <a-button v-if="keyword || filterDepartmentId != null || filterRoleKey" @click="clearFilters">
          重置筛选
        </a-button>
      </div>
      <div class="org-actions">
        <a-button :loading="loading" @click="refresh">刷新</a-button>
        <a-button type="primary" @click="openCreate">新建人员</a-button>
      </div>
    </div>

    <a-alert v-if="error" :message="error" type="error" show-icon closable @close="error = ''" />
    <a-alert v-if="notice" :message="notice" type="success" show-icon closable @close="notice = ''" />
    <a-alert
      v-if="accountError"
      :message="`认证账号暂不可用：${accountError}`"
      type="warning"
      show-icon
    />

    <a-table
      :columns="columns"
      :data-source="rows"
      :loading="loading"
      :pagination="{ pageSize: 15, showSizeChanger: false }"
      row-key="id"
      size="middle"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'enabled'">
          <a-tag :color="record.enabled ? 'green' : 'default'">
            {{ record.enabled ? "启用" : "停用" }}
          </a-tag>
        </template>

        <template v-else-if="column.key === 'assignments'">
          <template v-if="record.assignments.length">
            <a-tag
              v-for="a in record.assignments"
              :key="a.id"
              :color="isPlatformRole(a.roleKey) ? 'purple' : 'blue'"
            >
              {{ a.departmentId != null ? `${departmentNameMap.get(a.departmentId) ?? '部门#' + a.departmentId} · ` : "平台 · " }}{{ roleMap.get(a.roleKey)?.name ?? a.roleKey }}
            </a-tag>
          </template>
          <span v-else class="muted">未分配任职</span>
        </template>

        <template v-else-if="column.key === 'authAccount'">
          <a-tag v-if="accountMap.get(record.id)" color="cyan">{{ accountMap.get(record.id) }}</a-tag>
          <span v-else class="muted">{{ accountsReady ? "未绑定" : "暂不可用" }}</span>
        </template>

        <template v-else-if="column.key === 'actions'">
          <a-button type="link" size="small" @click="openEdit(record)">管理任职与账号</a-button>
        </template>
      </template>
    </a-table>

    <a-drawer
      v-model:open="drawerOpen"
      :title="editingUser ? `人员管理 · ${editingUser.realName || editingUser.username}` : '新建业务人员'"
      width="580"
      :destroy-on-close="false"
    >
      <a-alert v-if="error" :message="error" type="error" show-icon style="margin-bottom: 12px" />
      <a-form layout="vertical">
        <a-form-item v-if="!editingUser" label="业务用户名" required>
          <a-input v-model:value="userDraft.username" :maxlength="50" placeholder="例如：inspect02" />
        </a-form-item>
        <a-form-item label="姓名" required>
          <a-input v-model:value="userDraft.realName" :maxlength="50" placeholder="请输入真实姓名" />
        </a-form-item>
        <a-form-item v-if="editingUser" label="启用状态">
          <a-switch v-model:checked="userDraft.enabled" checked-children="启用" un-checked-children="停用" />
        </a-form-item>
        <a-button type="primary" :loading="saving" @click="saveUserProfile">
          {{ editingUser ? "保存基本信息" : "创建业务人员" }}
        </a-button>
      </a-form>

      <template v-if="editingUser">
        <a-divider orientation="left">部门与角色任职</a-divider>
        <div class="assignment-list">
          <div v-for="(row, idx) in assignmentDraft" :key="idx" class="assignment-row">
            <a-select
              v-model:value="row.roleKey"
              style="width: 170px"
              placeholder="选择角色"
              @change="onRoleChange(row)"
            >
              <a-select-option v-for="role in data?.roles" :key="role.key" :value="role.key">
                {{ role.name }}
              </a-select-option>
            </a-select>
            <a-select
              v-if="!isPlatformRole(row.roleKey)"
              v-model:value="row.departmentId"
              style="flex: 1"
              placeholder="选择所属部门"
            >
              <a-select-option v-for="dept in data?.departments" :key="dept.id" :value="dept.id">
                {{ dept.name }}
              </a-select-option>
            </a-select>
            <span v-else class="platform-hint">平台级任职（全平台生效）</span>
            <a-button danger type="link" size="small" @click="assignmentDraft.splice(idx, 1)">移除</a-button>
          </div>
          <a-space>
            <a-button @click="addAssignment">新增任职</a-button>
            <a-button type="primary" :loading="saving" @click="saveAssignments">保存任职</a-button>
          </a-space>
        </div>

        <a-divider orientation="left">认证登录账号</a-divider>
        <template v-if="!accountsReady">
          <a-alert :message="`认证账号暂不可用：${accountError || '服务未连接'}`" type="warning" show-icon />
        </template>
        <template v-else-if="editingAccount">
          <p>当前绑定登录账号：<a-tag color="cyan">{{ editingAccount }}</a-tag></p>
          <a-space>
            <a-input-password
              v-model:value="accountDraft.resetPassword"
              placeholder="输入 8–64 位新密码"
              style="width: 240px"
            />
            <a-popconfirm
              title="重置密码将立即使该用户当前会话下线，确定继续吗？"
              ok-text="确认重置"
              cancel-text="取消"
              @confirm="resetPassword"
            >
              <a-button :loading="saving">重置密码</a-button>
            </a-popconfirm>
          </a-space>
        </template>
        <template v-else>
          <a-form layout="vertical">
            <a-form-item>
              <a-checkbox v-model:checked="accountDraft.bindExisting">绑定已有认证账号</a-checkbox>
            </a-form-item>
            <a-form-item label="登录账号（6–20 位数字）">
              <a-input
                v-model:value="accountDraft.account"
                inputmode="numeric"
                :maxlength="20"
                placeholder="例如：10002026"
              />
            </a-form-item>
            <a-form-item v-if="!accountDraft.bindExisting" label="初始密码（8–64 位）">
              <a-input-password v-model:value="accountDraft.password" :maxlength="64" placeholder="请输入初始密码" />
            </a-form-item>
            <a-button type="primary" :loading="saving" @click="saveAuthAccount">
              {{ accountDraft.bindExisting ? "绑定账号" : "创建并绑定账号" }}
            </a-button>
          </a-form>
        </template>

        <a-divider orientation="left">有效权限来源（{{ sources.length }} 项）</a-divider>
        <a-table
          v-if="sources.length"
          :data-source="sources"
          :pagination="false"
          size="small"
          :row-key="(r: GrantSource) => `${r.assignmentId}-${r.permission}`"
          :columns="[
            { title: '权限动作', dataIndex: 'permission', key: 'permission' },
            { title: '来源角色', dataIndex: 'roleName', key: 'roleName' },
            { title: '来源部门', dataIndex: 'departmentName', key: 'departmentName' },
            { title: '状态', key: 'effective' },
          ]"
        >
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'effective'">
              <a-tag :color="record.effective ? 'green' : 'default'">{{ record.effective ? "生效" : "未生效" }}</a-tag>
            </template>
          </template>
        </a-table>
        <p v-else class="muted">当前人员暂无生效权限来源。</p>
      </template>
    </a-drawer>
  </div>
</template>

<style scoped>
.org-page {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}

.org-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
}

.org-filters,
.org-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
}

.assignment-list {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}

.assignment-row {
  display: flex;
  align-items: center;
  gap: var(--space-2);
}

.platform-hint {
  flex: 1;
  font-size: var(--text-xs);
  color: var(--color-ink-4);
}

.muted {
  color: var(--color-ink-4);
  font-size: var(--text-xs);
}
</style>
