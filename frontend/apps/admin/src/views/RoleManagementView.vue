<script setup lang="ts">
import { computed, onMounted, reactive, ref } from "vue";
import { useRouter } from "vue-router";
import {
  createRole, managementOverview, updateRole,
  type ManagedRole, type ManagementOverview,
} from "../api/systemManagement";
import {
  rolePermissionTree, toggleMenuPermissions, toggleRolePermission,
  type MenuPermissionNode,
} from "../rolePermissionTree";

const router = useRouter();
const data = ref<ManagementOverview>();
const loading = ref(false);
const saving = ref(false);
const keyword = ref("");
const error = ref("");
const notice = ref("");

const drawerOpen = ref(false);
const editingRole = ref<ManagedRole | null>(null);
const draft = reactive({
  key: "",
  name: "",
  enabled: true,
  permissions: [] as string[],
});

const permissionTree = computed(() =>
  rolePermissionTree(data.value?.menus ?? [], data.value?.permissions ?? []),
);

const rows = computed(() => {
  const q = keyword.value.trim().toLowerCase();
  const users = data.value?.users ?? [];
  return (data.value?.roles ?? [])
    .filter((r) => !q || r.name.toLowerCase().includes(q) || r.key.toLowerCase().includes(q))
    .map((role) => {
      const memberCount = users.filter((u) => u.assignments.some((a) => a.roleKey === role.key)).length;
      return { ...role, memberCount };
    });
});

const columns = [
  { title: "角色名称", dataIndex: "name", key: "name", width: 180 },
  { title: "角色标识", dataIndex: "key", key: "key", width: 160 },
  { title: "类型", dataIndex: "platform", key: "platform", width: 110 },
  { title: "状态", dataIndex: "enabled", key: "enabled", width: 92 },
  { title: "权限动作数", key: "permCount", width: 110, align: "right" as const },
  { title: "已分配人员", dataIndex: "memberCount", key: "memberCount", width: 110, align: "right" as const },
  { title: "操作", key: "actions", width: 160 },
];

async function refresh() {
  loading.value = true;
  error.value = "";
  try {
    data.value = await managementOverview();
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : "无法加载角色数据";
  } finally {
    loading.value = false;
  }
}

function openCreate() {
  editingRole.value = null;
  Object.assign(draft, { key: "", name: "", enabled: true, permissions: [] });
  error.value = "";
  notice.value = "";
  drawerOpen.value = true;
}

function openEdit(role: ManagedRole) {
  editingRole.value = role;
  Object.assign(draft, {
    key: role.key,
    name: role.name,
    enabled: role.enabled,
    permissions: [...role.permissions],
  });
  error.value = "";
  notice.value = "";
  drawerOpen.value = true;
}

function menuSelected(menu: MenuPermissionNode) {
  return menu.permissions.every((p) => draft.permissions.includes(p.key));
}

function menuIndeterminate(menu: MenuPermissionNode) {
  const count = menu.permissions.filter((p) => draft.permissions.includes(p.key)).length;
  return count > 0 && count < menu.permissions.length;
}

function toggleMenu(menu: MenuPermissionNode, checked: boolean) {
  draft.permissions = toggleMenuPermissions(draft.permissions, menu, checked);
}

function togglePermission(key: string, checked: boolean) {
  draft.permissions = toggleRolePermission(draft.permissions, key, checked);
}

async function save() {
  if (editingRole.value?.platform) return;
  if (!editingRole.value && !draft.key.trim()) {
    error.value = "请输入角色标识";
    return;
  }
  if (!draft.name.trim()) {
    error.value = "请输入角色名称";
    return;
  }
  saving.value = true;
  error.value = "";
  notice.value = "";
  try {
    if (editingRole.value) {
      await updateRole(editingRole.value.key, {
        name: draft.name.trim(),
        enabled: draft.enabled,
        permissions: draft.permissions,
      });
      notice.value = "角色权限已更新";
    } else {
      await createRole({
        key: draft.key.trim(),
        name: draft.name.trim(),
        enabled: draft.enabled,
        permissions: draft.permissions,
      });
      notice.value = "业务角色已创建";
    }
    drawerOpen.value = false;
    await refresh();
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : "保存角色失败";
  } finally {
    saving.value = false;
  }
}

function viewRoleUsers(roleKey: string) {
  void router.push({ path: "/org-users", query: { roleKey } });
}

onMounted(() => {
  void refresh();
});
</script>

<template>
  <div class="org-page">
    <div class="org-toolbar">
      <div class="org-filters">
        <a-input-search
          v-model:value="keyword"
          placeholder="搜索角色名称或标识"
          allow-clear
          style="width: 240px"
        />
      </div>
      <div class="org-actions">
        <a-button :loading="loading" @click="refresh">刷新</a-button>
        <a-button type="primary" @click="openCreate">新建业务角色</a-button>
      </div>
    </div>

    <a-alert v-if="error" :message="error" type="error" show-icon closable @close="error = ''" />
    <a-alert v-if="notice" :message="notice" type="success" show-icon closable @close="notice = ''" />

    <a-table
      :columns="columns"
      :data-source="rows"
      :loading="loading"
      :pagination="false"
      row-key="key"
      size="middle"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'platform'">
          <a-tag :color="record.platform ? 'purple' : 'blue'">
            {{ record.platform ? "平台固定" : "业务角色" }}
          </a-tag>
        </template>

        <template v-else-if="column.key === 'enabled'">
          <a-tag :color="record.enabled ? 'green' : 'default'">
            {{ record.enabled ? "启用" : "停用" }}
          </a-tag>
        </template>

        <template v-else-if="column.key === 'permCount'">
          {{ record.permissions.length }}
        </template>

        <template v-else-if="column.key === 'memberCount'">
          <a-button type="link" size="small" @click="viewRoleUsers(record.key)">
            {{ record.memberCount }} 人
          </a-button>
        </template>

        <template v-else-if="column.key === 'actions'">
          <a-space size="small">
            <a-button type="link" size="small" @click="openEdit(record)">
              {{ record.platform ? "查看" : "配置权限" }}
            </a-button>
            <a-button type="link" size="small" @click="viewRoleUsers(record.key)">查看人员</a-button>
          </a-space>
        </template>
      </template>
    </a-table>

    <a-drawer
      v-model:open="drawerOpen"
      :title="editingRole ? `角色配置 · ${editingRole.name}` : '新建业务角色'"
      width="560"
      :destroy-on-close="false"
    >
      <a-alert v-if="error" :message="error" type="error" show-icon style="margin-bottom: 12px" />
      <a-alert
        v-if="editingRole?.platform"
        message="平台管理员角色固定，不可编辑权限，仅支持在用户管理中查看任职。"
        type="info"
        show-icon
      />

      <template v-else>
        <a-form layout="vertical">
          <a-form-item v-if="!editingRole" label="角色标识" required>
            <a-input v-model:value="draft.key" :maxlength="60" placeholder="例如：building_inspector" />
          </a-form-item>
          <a-form-item label="角色名称" required>
            <a-input v-model:value="draft.name" :maxlength="100" placeholder="例如：楼栋巡检员" />
          </a-form-item>
          <a-form-item label="启用状态">
            <a-switch v-model:checked="draft.enabled" checked-children="启用" un-checked-children="停用" />
          </a-form-item>
        </a-form>

        <a-divider orientation="left">菜单与动作权限（已选 {{ draft.permissions.length }} 项）</a-divider>
        <div class="perm-tree">
          <div v-for="group in permissionTree" :key="group.label" class="perm-group">
            <div class="perm-group-title">{{ group.label }}</div>
            <div v-for="menu in group.menus" :key="menu.key" class="perm-node">
              <label class="perm-head">
                <input
                  type="checkbox"
                  :checked="menuSelected(menu)"
                  :indeterminate.prop="menuIndeterminate(menu)"
                  @change="toggleMenu(menu, ($event.target as HTMLInputElement).checked)"
                />
                <strong>{{ menu.label }}</strong>
                <span class="muted">{{ menu.key }}</span>
              </label>
              <div class="perm-items">
                <label v-for="perm in menu.permissions" :key="perm.key" class="perm-item">
                  <input
                    type="checkbox"
                    :value="perm.key"
                    :checked="draft.permissions.includes(perm.key)"
                    @change="togglePermission(perm.key, ($event.target as HTMLInputElement).checked)"
                  />
                  <span>{{ perm.label }}</span>
                </label>
              </div>
            </div>
          </div>
        </div>
      </template>

      <template #footer>
        <div class="drawer-footer">
          <a-button @click="drawerOpen = false">关闭</a-button>
          <a-button v-if="!editingRole?.platform" type="primary" :loading="saving" @click="save">
            保存角色
          </a-button>
        </div>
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
  align-items: center;
  gap: var(--space-2);
}

.perm-tree {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}

.perm-node {
  padding: 10px 12px;
  border: 1px solid var(--color-line);
  border-radius: var(--radius-sm);
  background: var(--color-bg-page);
}

.perm-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
  cursor: pointer;
}

.perm-items {
  display: flex;
  flex-wrap: wrap;
  gap: 10px 16px;
  padding-left: 22px;
}

.perm-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--text-sm);
  cursor: pointer;
}

.muted {
  color: var(--color-ink-4);
  font-size: var(--text-xs);
}

.drawer-footer {
  display: flex;
  justify-content: flex-end;
  gap: var(--space-2);
}
</style>
