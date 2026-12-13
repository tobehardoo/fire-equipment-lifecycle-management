<script setup lang="ts">
import { computed, onMounted, reactive, ref } from "vue";
import { useRouter } from "vue-router";
import {
  createDepartment, managementOverview, updateDepartment,
  type ManagedDepartment, type ManagementOverview,
} from "../api/systemManagement";

const router = useRouter();
const data = ref<ManagementOverview>();
const loading = ref(false);
const saving = ref(false);
const keyword = ref("");
const error = ref("");
const notice = ref("");

const drawerOpen = ref(false);
const editingId = ref<number | null>(null);
const draft = reactive({
  name: "",
  enabled: true,
  allBuildings: true,
  buildings: [] as string[],
});

const roleNameMap = computed(() =>
  new Map((data.value?.roles ?? []).map((r) => [r.key, r.name])),
);

const rows = computed(() => {
  const q = keyword.value.trim().toLowerCase();
  const users = data.value?.users ?? [];
  return (data.value?.departments ?? [])
    .filter((d) => !q || d.name.toLowerCase().includes(q))
    .map((dept) => {
      const members = users.filter((u) => u.assignments.some((a) => a.departmentId === dept.id));
      const roleKeys = Array.from(
        new Set(
          members.flatMap((u) =>
            u.assignments.filter((a) => a.departmentId === dept.id).map((a) => a.roleKey),
          ),
        ),
      );
      return {
        ...dept,
        memberCount: members.length,
        members,
        roles: roleKeys.map((key) => ({ key, name: roleNameMap.value.get(key) ?? key })),
      };
    });
});

const editingMembers = computed(() => {
  if (editingId.value == null) return [];
  return rows.value.find((r) => r.id === editingId.value)?.members ?? [];
});

const columns = [
  { title: "部门名称", dataIndex: "name", key: "name", width: 200 },
  { title: "状态", dataIndex: "enabled", key: "enabled", width: 92 },
  { title: "负责楼栋范围", key: "buildings", width: 240 },
  { title: "部门内角色", key: "roles", width: 200 },
  { title: "人员数", dataIndex: "memberCount", key: "memberCount", width: 100, align: "right" as const },
  { title: "操作", key: "actions", width: 150 },
];

async function refresh() {
  loading.value = true;
  error.value = "";
  try {
    data.value = await managementOverview();
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : "无法加载部门数据";
  } finally {
    loading.value = false;
  }
}

function openCreate() {
  editingId.value = null;
  Object.assign(draft, { name: "", enabled: true, allBuildings: true, buildings: [] });
  error.value = "";
  notice.value = "";
  drawerOpen.value = true;
}

function openEdit(dept: ManagedDepartment) {
  editingId.value = dept.id;
  Object.assign(draft, {
    name: dept.name,
    enabled: dept.enabled,
    allBuildings: dept.allBuildings,
    buildings: [...dept.buildings],
  });
  error.value = "";
  notice.value = "";
  drawerOpen.value = true;
}

async function save() {
  if (!draft.name.trim()) {
    error.value = "请输入部门名称";
    return;
  }
  if (!draft.allBuildings && draft.buildings.length === 0) {
    error.value = "指定楼栋模式至少选择一个楼栋";
    return;
  }
  saving.value = true;
  error.value = "";
  notice.value = "";
  const payload = {
    name: draft.name.trim(),
    enabled: draft.enabled,
    allBuildings: draft.allBuildings,
    buildings: draft.allBuildings ? [] : draft.buildings,
  };
  try {
    if (editingId.value != null) {
      await updateDepartment(editingId.value, payload);
      notice.value = "部门信息已更新";
    } else {
      await createDepartment(payload);
      notice.value = "部门已创建";
    }
    drawerOpen.value = false;
    await refresh();
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : "保存部门失败";
  } finally {
    saving.value = false;
  }
}

function viewDepartmentUsers(deptId: number) {
  void router.push({ path: "/org-users", query: { departmentId: String(deptId) } });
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
          placeholder="搜索部门名称"
          allow-clear
          style="width: 240px"
        />
      </div>
      <div class="org-actions">
        <a-button :loading="loading" @click="refresh">刷新</a-button>
        <a-button type="primary" @click="openCreate">新建部门</a-button>
      </div>
    </div>

    <a-alert v-if="error" :message="error" type="error" show-icon closable @close="error = ''" />
    <a-alert v-if="notice" :message="notice" type="success" show-icon closable @close="notice = ''" />

    <a-table
      :columns="columns"
      :data-source="rows"
      :loading="loading"
      :pagination="false"
      row-key="id"
      size="middle"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'enabled'">
          <a-tag :color="record.enabled ? 'green' : 'default'">
            {{ record.enabled ? "启用" : "停用" }}
          </a-tag>
        </template>

        <template v-else-if="column.key === 'buildings'">
          <a-tag v-if="record.allBuildings" color="blue">全部楼栋</a-tag>
          <template v-else-if="record.buildings.length">
            <a-tag v-for="b in record.buildings" :key="b">{{ b }}</a-tag>
          </template>
          <span v-else class="muted">未配置楼栋</span>
        </template>

        <template v-else-if="column.key === 'roles'">
          <template v-if="record.roles.length">
            <a-tag v-for="role in record.roles" :key="role.key" color="geekblue">{{ role.name }}</a-tag>
          </template>
          <span v-else class="muted">暂无任职角色</span>
        </template>

        <template v-else-if="column.key === 'memberCount'">
          <a-button type="link" size="small" @click="viewDepartmentUsers(record.id)">
            {{ record.memberCount }} 人
          </a-button>
        </template>

        <template v-else-if="column.key === 'actions'">
          <a-space size="small">
            <a-button type="link" size="small" @click="openEdit(record)">编辑</a-button>
            <a-button type="link" size="small" @click="viewDepartmentUsers(record.id)">查看成员</a-button>
          </a-space>
        </template>
      </template>
    </a-table>

    <a-drawer
      v-model:open="drawerOpen"
      :title="editingId != null ? '编辑部门' : '新建部门'"
      width="480"
      :destroy-on-close="false"
    >
      <a-alert v-if="error" :message="error" type="error" show-icon style="margin-bottom: 12px" />
      <a-form layout="vertical">
        <a-form-item label="部门名称" required>
          <a-input v-model:value="draft.name" :maxlength="100" placeholder="例如：安全保卫部" />
        </a-form-item>
        <a-form-item label="启用状态">
          <a-switch v-model:checked="draft.enabled" checked-children="启用" un-checked-children="停用" />
        </a-form-item>
        <a-form-item label="楼栋数据范围">
          <a-radio-group v-model:value="draft.allBuildings">
            <a-radio :value="true">全部楼栋</a-radio>
            <a-radio :value="false">指定楼栋</a-radio>
          </a-radio-group>
        </a-form-item>
        <a-form-item v-if="!draft.allBuildings" label="负责楼栋" required>
          <a-checkbox-group
            v-if="data?.buildings.length"
            v-model:value="draft.buildings"
            :options="data.buildings"
          />
          <span v-else class="muted">请先在基础配置中维护楼栋点位。</span>
        </a-form-item>
      </a-form>

      <template v-if="editingId != null">
        <a-divider orientation="left">部门成员（{{ editingMembers.length }} 人）</a-divider>
        <a-list v-if="editingMembers.length" size="small" :data-source="editingMembers">
          <template #renderItem="{ item }">
            <a-list-item>
              <span>{{ item.realName || item.username }}（{{ item.username }}）</span>
              <a-tag :color="item.enabled ? 'green' : 'default'">{{ item.enabled ? "启用" : "停用" }}</a-tag>
            </a-list-item>
          </template>
        </a-list>
        <p v-else class="muted">当前部门暂无任职人员，可在「用户管理」中分配。</p>
      </template>

      <template #footer>
        <div class="drawer-footer">
          <a-button @click="drawerOpen = false">取消</a-button>
          <a-button type="primary" :loading="saving" @click="save">保存部门</a-button>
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
