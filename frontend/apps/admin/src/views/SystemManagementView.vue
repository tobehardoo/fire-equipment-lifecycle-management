<script setup lang="ts">
import { computed, onMounted, reactive, ref } from "vue";
import AgentSettings from "../../../agent/src/components/ApiSettings.vue";
import BusinessAudit from "./BusinessAdministrationView.vue";
import {
  managementOverview, managementSources, managementAudit, managedAccounts, managedAccountAudit,
  createRole, updateRole, createDepartment, updateDepartment, createManagedUser, updateManagedUser,
  replaceAssignments, updateMenu, createDictionaryType, updateDictionaryType, createDictionaryItem,
  updateDictionaryItem, createAuthAccount, bindAuthAccount, resetAuthPassword,
  type ManagementOverview, type GrantSource, type ManagementAudit, type AuthAccount,
  type AuthAudit,
} from "../api/systemManagement";
import { rolePermissionTree, toggleMenuPermissions, toggleRolePermission, type MenuPermissionNode } from "../rolePermissionTree";

type Tab = "users" | "roles" | "departments" | "menus" | "dictionaries" | "api" | "audit";
const tab = ref<Tab>("users");
const tabs: Array<{ key: Tab; label: string }> = [
  { key: "users", label: "人员与任职" }, { key: "roles", label: "角色权限" },
  { key: "departments", label: "部门楼栋" }, { key: "menus", label: "菜单" },
  { key: "dictionaries", label: "字典" }, { key: "api", label: "Agent API" },
  { key: "audit", label: "审计" },
];
const data = ref<ManagementOverview>();
const accounts = ref<AuthAccount[]>([]);
const accountsReady = ref(false);
const accountError = ref("");
const sources = ref<GrantSource[]>([]);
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
const roleKey = ref("");
const roleDraft = reactive({ key: "", name: "", enabled: true, permissions: [] as string[] });
const departmentId = ref(0);
const departmentDraft = reactive({ name: "", enabled: true, allBuildings: true, buildings: [] as string[] });
const userId = ref(0);
const userDraft = reactive({ username: "", realName: "", enabled: false });
const assignmentDraft = ref<Array<{ roleKey: string; departmentId: number | null }>>([]);
const accountDraft = reactive({ account: "", password: "", resetPassword: "", bindExisting: false });
const menuKey = ref("");
const menuDraft = reactive({ label: "", group: "", icon: "", order: 0, enabled: true });
const typeKey = ref("");
const typeDraft = reactive({ key: "", name: "", enabled: true });
const itemId = ref(0);
const itemDraft = reactive({ typeKey: "", key: "", label: "", order: 0, enabled: true });
const selectedUser = computed(() => data.value?.users.find((entry) => entry.id === userId.value));
const selectedDepartment = computed(() => data.value?.departments.find((entry) => entry.id === departmentId.value));
const selectedRole = computed(() => data.value?.roles.find((entry) => entry.key === roleKey.value));
const selectedMenu = computed(() => data.value?.menus.find((entry) => entry.key === menuKey.value));
const selectedType = computed(() => data.value?.dictionaryTypes.find((entry) => entry.key === typeKey.value));
const selectedItem = computed(() => data.value?.dictionaryItems.find((entry) => entry.id === itemId.value));
const accountForUser = computed(() => accounts.value.find((entry) => entry.business_user_id === userId.value));
const permissionTree = computed(() => rolePermissionTree(data.value?.menus ?? [], data.value?.permissions ?? []));

function toggleMenu(menu: MenuPermissionNode, checked: boolean) {
  roleDraft.permissions = toggleMenuPermissions(roleDraft.permissions, menu, checked);
}

function togglePermission(key: string, event: Event) {
  roleDraft.permissions = toggleRolePermission(roleDraft.permissions, key,
    (event.target as HTMLInputElement).checked);
}

function menuSelected(menu: MenuPermissionNode) {
  return menu.permissions.every((permission) => roleDraft.permissions.includes(permission.key));
}

async function refresh() {
  data.value = await managementOverview();
  try {
    accounts.value = await managedAccounts(); accountsReady.value = true; accountError.value = "";
  } catch (cause) {
    accountsReady.value = false;
    accountError.value = cause instanceof Error ? cause.message : "认证账号服务不可用";
  }
}
async function perform(message: string, action: () => Promise<unknown>) {
  if (busy.value) return;
  busy.value = true; error.value = ""; notice.value = "";
  try { await action(); await refresh(); notice.value = message; }
  catch (cause) { error.value = cause instanceof Error ? cause.message : "操作失败，请重试"; }
  finally { busy.value = false; }
}
function selectRole() {
  const selected = selectedRole.value;
  Object.assign(roleDraft, selected ? { key: selected.key, name: selected.name, enabled: selected.enabled, permissions: [...selected.permissions] }
    : { key: "", name: "", enabled: true, permissions: [] });
}
function selectDepartment() {
  const selected = selectedDepartment.value;
  Object.assign(departmentDraft, selected ? { name: selected.name, enabled: selected.enabled, allBuildings: selected.allBuildings, buildings: [...selected.buildings] }
    : { name: "", enabled: true, allBuildings: true, buildings: [] });
}
async function selectUser() {
  const selected = selectedUser.value;
  accountDraft.password = "";
  accountDraft.resetPassword = "";
  accountDraft.account = "";
  Object.assign(userDraft, selected ? { username: selected.username, realName: selected.realName, enabled: selected.enabled }
    : { username: "", realName: "", enabled: false });
  assignmentDraft.value = selected?.assignments.map((entry) => ({ roleKey: entry.roleKey, departmentId: entry.departmentId })) ?? [];
  sources.value = selected ? await managementSources(selected.id) : [];
}
function selectMenu() {
  const selected = selectedMenu.value;
  Object.assign(menuDraft, selected ? { label: selected.label, group: selected.group, icon: selected.icon, order: selected.order, enabled: selected.enabled }
    : { label: "", group: "", icon: "", order: 0, enabled: true });
}
function selectType() {
  const selected = selectedType.value;
  Object.assign(typeDraft, selected ? { key: selected.key, name: selected.name, enabled: selected.enabled }
    : { key: "", name: "", enabled: true });
  itemId.value = 0; selectItem();
  itemDraft.typeKey = typeKey.value;
}
function selectItem() {
  const selected = selectedItem.value;
  Object.assign(itemDraft, selected ? { typeKey: selected.typeKey, key: selected.key, label: selected.label, order: selected.order, enabled: selected.enabled }
    : { typeKey: typeKey.value, key: "", label: "", order: 0, enabled: true });
}
async function saveRole() {
  await perform("角色权限已保存；新请求立即按当前授权判定。", async () => {
    const payload = { name: roleDraft.name, enabled: roleDraft.enabled, permissions: roleDraft.permissions };
    if (roleKey.value) await updateRole(roleKey.value, payload);
    else { await createRole({ key: roleDraft.key, ...payload }); roleKey.value = roleDraft.key; }
  });
}
async function saveDepartment() {
  await perform("部门楼栋范围已保存。", async () => {
    const payload = { ...departmentDraft, buildings: departmentDraft.allBuildings ? [] : departmentDraft.buildings };
    if (departmentId.value) await updateDepartment(departmentId.value, payload);
    else departmentId.value = await createDepartment(payload);
  });
}
async function saveUser() {
  await perform(userId.value ? "人员状态已保存。" : "人员已建档，默认停用；请配置任职与认证账号后启用。", async () => {
    if (userId.value) await updateManagedUser(userId.value, { realName: userDraft.realName, enabled: userDraft.enabled });
    else userId.value = await createManagedUser({ username: userDraft.username, realName: userDraft.realName });
  });
  await selectUser();
}
async function saveAssignments() {
  if (!userId.value) return;
  await perform("人员任职已保存。", () => replaceAssignments(userId.value, assignmentDraft.value));
  await selectUser();
}
async function saveAccount() {
  const user = selectedUser.value;
  if (!user) return;
  await perform(accountDraft.bindExisting ? "已有认证账号已绑定，旧会话已撤销。" : "认证账号已创建。", async () => {
    if (accountDraft.bindExisting) await bindAuthAccount(accountDraft.account, user.username);
    else await createAuthAccount(accountDraft.account, user.username, accountDraft.password);
    accountDraft.password = "";
  });
}
async function resetPassword() {
  if (!userId.value) return;
  await perform("密码已重置，原会话已撤销。", async () => {
    await resetAuthPassword(userId.value, accountDraft.resetPassword);
    accountDraft.resetPassword = "";
  });
}
async function saveType() {
  await perform("字典类型已保存。", async () => {
    const payload = { name: typeDraft.name, enabled: typeDraft.enabled };
    if (typeKey.value) await updateDictionaryType(typeKey.value, payload);
    else { await createDictionaryType({ key: typeDraft.key, ...payload }); typeKey.value = typeDraft.key; }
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
  auditBusy.value = true; auditError.value = "";
  try {
    const history = await managementAudit({ current: page, size: 20,
      actorId: auditFilter.actorId ? Number(auditFilter.actorId) : undefined,
      action: auditFilter.action.trim(), targetType: auditFilter.targetType.trim(),
      targetKey: auditFilter.targetKey.trim() });
    audits.value = history.records; auditPage.value = history.current; auditPages.value = history.pages;
  } catch (cause) { auditError.value = cause instanceof Error ? cause.message : "无法加载系统管理审计"; }
  finally { auditBusy.value = false; }
}
async function loadAuthAudit(page = 1) {
  if (authAuditBusy.value) return;
  authAuditBusy.value = true; authAuditError.value = "";
  try {
    const history = await managedAccountAudit({ current: page, size: 20,
      action: authAuditFilter.action.trim(), target_account: authAuditFilter.target_account.trim() });
    accountAudits.value = history.records; authAuditPage.value = history.current; authAuditPages.value = history.pages;
  } catch (cause) { authAuditError.value = cause instanceof Error ? cause.message : "无法加载认证审计"; }
  finally { authAuditBusy.value = false; }
}
function openAudit() {
  void loadManagementAudit();
  void loadAuthAudit();
}
onMounted(async () => { try { await refresh(); } catch (cause) { error.value = cause instanceof Error ? cause.message : "无法加载系统管理数据"; } });
</script>

<template>
  <div class="operations-stack system-management">
    <nav class="management-tabs" aria-label="系统管理模块">
      <button v-for="entry in tabs" :key="entry.key" type="button" :class="{ active: tab === entry.key }"
        @click="tab = entry.key; error = ''; notice = ''; if (entry.key === 'audit') openAudit()">{{ entry.label }}</button>
    </nav>
    <p v-if="error" class="operations-error" role="alert">{{ error }}</p>
    <p v-if="notice" class="operations-success" role="status">{{ notice }}</p>
    <section v-if="tab === 'users'" class="operations-card operations-stack">
      <h2>业务人员与任职</h2>
      <p>新人员先建档，再配置任职、创建或绑定认证账号，最后启用。停用、撤销任职后，后续请求立即失去权限。</p>
      <label>编辑人员<select v-model.number="userId" @change="selectUser"><option :value="0">新增人员</option>
        <option v-for="user in data?.users" :key="user.id" :value="user.id">{{ user.realName }} · {{ user.username }} {{ user.enabled ? '' : '（停用）' }}</option>
      </select></label>
      <form class="operations-form" @submit.prevent="saveUser">
        <label>业务用户名<input v-model="userDraft.username" required maxlength="50" :disabled="!!userId" /></label>
        <label>姓名<input v-model="userDraft.realName" required maxlength="50" /></label>
        <label v-if="userId" class="operations-choice"><input v-model="userDraft.enabled" type="checkbox" /> 启用人员</label>
        <button class="operations-button operations-primary" :disabled="busy">{{ userId ? '保存人员' : '新增停用人员' }}</button>
      </form>
      <template v-if="selectedUser">
        <h3>任职</h3>
        <div v-for="(assignment, index) in assignmentDraft" :key="index" class="operations-form">
          <label>角色<select v-model="assignment.roleKey"><option value="">请选择</option><option v-for="role in data?.roles.filter((entry) => entry.enabled)" :key="role.key" :value="role.key">{{ role.name }}</option></select></label>
          <label>部门<select v-model.number="assignment.departmentId" :disabled="data?.roles.find((entry) => entry.key === assignment.roleKey)?.platform"><option :value="null">平台直属</option><option v-for="department in data?.departments.filter((entry) => entry.enabled)" :key="department.id" :value="department.id">{{ department.name }}</option></select></label>
          <button type="button" class="operations-button" @click="assignmentDraft.splice(index, 1)">移除</button>
        </div>
        <div class="operations-form"><button type="button" class="operations-button" @click="assignmentDraft.push({ roleKey: '', departmentId: null })">添加任职</button>
          <button type="button" class="operations-button operations-primary" :disabled="busy" @click="saveAssignments">保存全部任职</button></div>
        <h3>当前授权来源</h3>
        <div class="operations-table-scroll"><table class="operations-table"><thead><tr><th>动作</th><th>角色</th><th>部门</th><th>楼栋范围</th><th>生效</th></tr></thead><tbody>
          <tr v-for="source in sources" :key="`${source.assignmentId}-${source.permission}`"><td>{{ source.permission }}</td><td>{{ source.roleName }}</td><td>{{ source.departmentName }}</td><td>{{ source.allBuildings ? '全部' : source.buildings.join('、') }}</td><td>{{ source.effective ? '是' : '否' }}</td></tr>
          <tr v-if="!sources.length"><td colspan="5">当前没有授权来源</td></tr>
        </tbody></table></div>
        <h3>认证账号</h3>
        <p v-if="accountError" class="operations-error" role="alert">认证账号暂不可用：{{ accountError }} <button type="button" class="operations-button" @click="refresh">重试</button></p>
        <p v-if="accountsReady && accountForUser">已绑定数字账号：{{ accountForUser.account }}</p>
        <form v-else-if="accountsReady" class="operations-form" @submit.prevent="saveAccount">
          <label>数字账号<input v-model="accountDraft.account" required inputmode="numeric" pattern="[0-9]{6,20}" autocomplete="off" /></label>
          <label class="operations-choice"><input v-model="accountDraft.bindExisting" type="checkbox" /> 绑定已注册账号</label>
          <label v-if="!accountDraft.bindExisting">初始密码<input v-model="accountDraft.password" type="password" required minlength="8" maxlength="64" autocomplete="new-password" /></label>
          <button class="operations-button" :disabled="busy">{{ accountDraft.bindExisting ? '绑定账号' : '创建账号' }}</button>
        </form>
        <form v-if="accountsReady && accountForUser" class="operations-form" @submit.prevent="resetPassword"><label>新密码<input v-model="accountDraft.resetPassword" type="password" required minlength="8" maxlength="64" autocomplete="new-password" /></label><button class="operations-button" :disabled="busy">重置密码并撤销会话</button></form>
      </template>
    </section>
    <section v-else-if="tab === 'roles'" class="operations-card operations-stack">
      <h2>角色动作权限</h2><label>角色<select v-model="roleKey" @change="selectRole"><option value="">新增业务角色</option><option v-for="role in data?.roles" :key="role.key" :value="role.key">{{ role.name }}{{ role.platform ? '（平台）' : '' }}</option></select></label>
      <p v-if="selectedRole?.platform">平台管理员角色固定，不能在此编辑。</p>
      <form v-else class="operations-stack" @submit.prevent="saveRole">
        <div class="operations-form"><label>角色编码<input v-model="roleDraft.key" required :disabled="!!roleKey" maxlength="60" /></label><label>角色名称<input v-model="roleDraft.name" required maxlength="100" /></label><label class="operations-choice"><input v-model="roleDraft.enabled" type="checkbox" /> 启用</label></div>
        <p>按已注册菜单分组配置动作。勾选操作会自动包含页面所需的查看动作；取消查看会同步取消依赖它的操作。菜单显示设置不授予权限。</p>
        <div class="permission-tree">
          <section v-for="group in permissionTree" :key="group.label" class="permission-group">
            <h3>{{ group.label }}</h3>
            <details v-for="menu in group.menus" :key="menu.key" open class="permission-menu">
              <summary>{{ menu.label }} <small>{{ menu.key }}</small></summary>
              <div class="permission-menu-actions">
                <button type="button" class="operations-button" @click="toggleMenu(menu, !menuSelected(menu))">{{ menuSelected(menu) ? '清空本页' : '全选本页' }}</button>
                <label v-for="permission in menu.permissions" :key="permission.key" class="operations-choice">
                  <input type="checkbox" :value="permission.key" :checked="roleDraft.permissions.includes(permission.key)" @change="togglePermission(permission.key, $event)" />{{ permission.label }} <small>{{ permission.key }}</small>
                </label>
              </div>
            </details>
          </section>
        </div>
        <button class="operations-button operations-primary" :disabled="busy">保存角色权限</button>
      </form>
    </section>
    <section v-else-if="tab === 'departments'" class="operations-card operations-stack">
      <h2>部门与楼栋</h2><label>部门<select v-model.number="departmentId" @change="selectDepartment"><option :value="0">新增部门</option><option v-for="department in data?.departments" :key="department.id" :value="department.id">{{ department.name }}</option></select></label>
      <form class="operations-stack" @submit.prevent="saveDepartment"><div class="operations-form"><label>部门名称<input v-model="departmentDraft.name" required maxlength="100" /></label><label class="operations-choice"><input v-model="departmentDraft.enabled" type="checkbox" /> 启用</label><label class="operations-choice"><input v-model="departmentDraft.allBuildings" type="checkbox" /> 全部楼栋</label></div>
        <div v-if="!departmentDraft.allBuildings" class="permission-grid"><label v-for="building in data?.buildings" :key="building" class="operations-choice"><input v-model="departmentDraft.buildings" type="checkbox" :value="building" />{{ building }}</label></div>
        <button class="operations-button operations-primary" :disabled="busy">保存部门</button></form>
      <p v-if="selectedDepartment?.legacyUserId">此部门由旧数据范围迁移，关联人员 ID：{{ selectedDepartment.legacyUserId }}。</p>
    </section>
    <section v-else-if="tab === 'menus'" class="operations-card operations-stack">
      <h2>已注册页面的导航配置</h2><p>菜单仅控制显示与排序，服务端动作权限仍独立生效。不能新增任意前端路由。</p>
      <label>页面<select v-model="menuKey" @change="selectMenu"><option value="">请选择</option><option v-for="menu in data?.menus" :key="menu.key" :value="menu.key">{{ menu.label }} · {{ menu.key }}</option></select></label>
      <form v-if="selectedMenu" class="operations-form" @submit.prevent="perform('菜单已保存。', () => updateMenu(menuKey, menuDraft))"><label>名称<input v-model="menuDraft.label" required maxlength="80" /></label><label>分组<input v-model="menuDraft.group" required maxlength="40" /></label><label>图标标识<input v-model="menuDraft.icon" maxlength="40" /></label><label>顺序<input v-model.number="menuDraft.order" type="number" min="0" max="10000" /></label><label class="operations-choice"><input v-model="menuDraft.enabled" type="checkbox" /> 显示</label><button class="operations-button operations-primary" :disabled="busy">保存菜单</button></form>
    </section>
    <section v-else-if="tab === 'dictionaries'" class="operations-card operations-stack">
      <h2>业务字典</h2><label>字典类型<select v-model="typeKey" @change="selectType"><option value="">新增类型</option><option v-for="entry in data?.dictionaryTypes" :key="entry.key" :value="entry.key">{{ entry.name }}</option></select></label>
      <form class="operations-form" @submit.prevent="saveType"><label>类型编码<input v-model="typeDraft.key" required :disabled="!!typeKey" maxlength="60" /></label><label>名称<input v-model="typeDraft.name" required maxlength="80" /></label><label class="operations-choice"><input v-model="typeDraft.enabled" type="checkbox" /> 启用</label><button class="operations-button operations-primary" :disabled="busy">保存类型</button></form>
      <template v-if="selectedType"><h3>字典项</h3><label>选择字典项<select v-model.number="itemId" @change="selectItem"><option :value="0">新增项</option><option v-for="entry in data?.dictionaryItems.filter((item) => item.typeKey === typeKey)" :key="entry.id" :value="entry.id">{{ entry.label }} · {{ entry.key }}</option></select></label>
        <form class="operations-form" @submit.prevent="saveItem"><label>项编码<input v-model="itemDraft.key" required :disabled="!!itemId" maxlength="60" /></label><label>显示名称<input v-model="itemDraft.label" required maxlength="100" /></label><label>顺序<input v-model.number="itemDraft.order" type="number" min="0" max="10000" /></label><label class="operations-choice"><input v-model="itemDraft.enabled" type="checkbox" /> 启用</label><button class="operations-button operations-primary" :disabled="busy">保存字典项</button></form></template>
    </section>
    <section v-else-if="tab === 'api'" class="operations-card"><h2>Agent API 连接</h2><AgentSettings /></section>
    <template v-else-if="tab === 'audit'">
      <section class="operations-card operations-stack"><h2>系统管理审计</h2>
        <form class="operations-form" @submit.prevent="loadManagementAudit()">
          <label>操作人<select v-model="auditFilter.actorId"><option value="">全部</option><option v-for="user in data?.users" :key="user.id" :value="user.id">{{ user.realName }} · {{ user.username }}</option></select></label>
          <label>操作<input v-model="auditFilter.action" maxlength="60" placeholder="如 update" /></label>
          <label>对象类型<input v-model="auditFilter.targetType" maxlength="60" placeholder="如 role" /></label>
          <label>对象编码<input v-model="auditFilter.targetKey" maxlength="100" /></label>
          <button class="operations-button" :disabled="auditBusy">查询</button>
        </form>
        <p v-if="auditError" class="operations-error" role="alert">{{ auditError }}</p>
        <div class="operations-table-scroll"><table class="operations-table"><thead><tr><th>时间</th><th>操作人</th><th>操作</th><th>对象</th><th>原值</th><th>新值</th></tr></thead><tbody><tr v-for="row in audits" :key="row.id"><td>{{ row.changedAt?.replace('T', ' ') }}</td><td>{{ row.actorName }}</td><td>{{ row.action }}</td><td>{{ row.targetType }} {{ row.targetKey }}</td><td><details><summary>查看</summary><pre>{{ row.beforeJson }}</pre></details></td><td><details><summary>查看</summary><pre>{{ row.afterJson }}</pre></details></td></tr><tr v-if="!audits.length && !auditBusy"><td colspan="6">没有符合条件的记录</td></tr></tbody></table></div>
        <div v-if="auditPages > 1" class="audit-pages"><button type="button" class="operations-button" :disabled="auditBusy || auditPage <= 1" @click="loadManagementAudit(auditPage - 1)">上一页</button><span>第 {{ auditPage }} / {{ auditPages }} 页</span><button type="button" class="operations-button" :disabled="auditBusy || auditPage >= auditPages" @click="loadManagementAudit(auditPage + 1)">下一页</button></div>
      </section>
      <section class="operations-card operations-stack"><h2>认证账号与 Agent 设置审计</h2>
        <form class="operations-form" @submit.prevent="loadAuthAudit()"><label>操作<input v-model="authAuditFilter.action" maxlength="100" placeholder="如 agent_settings" /></label><label>目标账号<input v-model="authAuditFilter.target_account" maxlength="100" /></label><button class="operations-button" :disabled="authAuditBusy">查询</button></form>
        <p v-if="authAuditError" class="operations-error" role="alert">{{ authAuditError }}</p>
        <div class="operations-table-scroll"><table class="operations-table"><thead><tr><th>时间</th><th>操作人</th><th>操作</th><th>对象</th><th>更改字段</th></tr></thead><tbody><tr v-for="row in accountAudits" :key="row.id"><td>{{ row.changed_at?.replace('T', ' ') }}</td><td>{{ row.actor_user_id }}</td><td>{{ row.action }}</td><td>{{ row.target_account }}</td><td>{{ row.details_json?.fields?.join('、') || '—' }}</td></tr><tr v-if="!accountAudits.length && !authAuditBusy"><td colspan="5">没有符合条件的记录</td></tr></tbody></table></div>
        <div v-if="authAuditPages > 1" class="audit-pages"><button type="button" class="operations-button" :disabled="authAuditBusy || authAuditPage <= 1" @click="loadAuthAudit(authAuditPage - 1)">上一页</button><span>第 {{ authAuditPage }} / {{ authAuditPages }} 页</span><button type="button" class="operations-button" :disabled="authAuditBusy || authAuditPage >= authAuditPages" @click="loadAuthAudit(authAuditPage + 1)">下一页</button></div>
      </section>
      <BusinessAudit audit-only />
    </template>
  </div>
</template>

<style scoped>
.management-tabs { display: flex; flex-wrap: wrap; gap: 8px; }
.management-tabs button { padding: 8px 13px; border: 1px solid var(--color-line-strong); border-radius: 6px; background: white; cursor: pointer; }
.management-tabs button.active { color: white; background: var(--color-brand); }
.permission-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap: 8px; }
.permission-tree { display: grid; grid-template-columns: repeat(auto-fit, minmax(270px, 1fr)); gap: 12px; align-items: start; }
.permission-group { border: 1px solid var(--color-line-strong); border-radius: 6px; padding: 12px; }
.permission-group h3 { margin: 0 0 10px; }
.permission-menu { border-top: 1px solid var(--color-line-strong); padding: 8px 0; }
.permission-menu summary { cursor: pointer; font-weight: 600; }
.permission-menu-actions { display: grid; gap: 7px; padding: 10px 0 0 12px; }
.permission-menu-actions button { justify-self: start; }
.permission-menu small { color: var(--color-text-muted); }
.audit-pages { display: flex; align-items: center; gap: 12px; }
.system-management form { align-items: end; }
.system-management pre { max-width: 350px; white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
