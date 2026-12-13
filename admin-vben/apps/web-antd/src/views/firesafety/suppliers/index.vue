<script lang="ts" setup>
import { onMounted, reactive, ref } from 'vue';

import { Page } from '@vben/common-ui';
import { message, Modal } from 'ant-design-vue';

import {
  createSupplier,
  deleteSupplier,
  fetchSuppliersPage,
  updateSupplier,
  type SupplierRecord,
} from '#/api/firesafety/suppliers';

defineOptions({ name: 'SupplierManagementView' });

const loading = ref(false);
const saving = ref(false);
const error = ref('');
const drawerError = ref('');
const rows = ref<SupplierRecord[]>([]);
const currentPage = ref(1);
const pageSize = ref(10);
const total = ref(0);

const filters = reactive({
  creditRating: undefined as string | undefined,
  name: '',
  status: undefined as number | undefined,
});

const drawerOpen = ref(false);
const editingId = ref<null | number>(null);
const draft = reactive({
  address: '',
  contactPerson: '',
  creditRating: 'A',
  email: '',
  name: '',
  phone: '',
  status: 1,
  supplierCode: '',
});

const STATUS_META: Record<number, { color: string; label: string }> = {
  1: { color: 'green', label: '合作中' },
  2: { color: 'default', label: '已终止' },
  3: { color: 'gold', label: '审核中' },
};

const RATING_COLOR: Record<string, string> = {
  A: 'green',
  B: 'blue',
  C: 'gold',
  D: 'red',
};

const columns = [
  { dataIndex: 'supplierCode', key: 'supplierCode', title: '供应商编码', width: 130 },
  { dataIndex: 'name', key: 'name', title: '供应商名称', width: 200 },
  { dataIndex: 'contactPerson', key: 'contactPerson', title: '联系人', width: 110 },
  { dataIndex: 'phone', key: 'phone', title: '联系电话', width: 135 },
  { dataIndex: 'creditRating', key: 'creditRating', title: '信用评级', width: 100 },
  { dataIndex: 'status', key: 'status', title: '合作状态', width: 100 },
  { dataIndex: 'address', key: 'address', ellipsis: true, title: '地址' },
  { fixed: 'right' as const, key: 'actions', title: '操作', width: 140 },
];

async function refresh(page = currentPage.value) {
  loading.value = true;
  error.value = '';
  try {
    const res = await fetchSuppliersPage({
      creditRating: filters.creditRating,
      current: page,
      name: filters.name.trim() || undefined,
      size: pageSize.value,
      status: filters.status,
    });
    rows.value = res.records ?? [];
    total.value = res.total ?? 0;
    currentPage.value = res.current ?? page;
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '加载供应商列表失败';
  } finally {
    loading.value = false;
  }
}

function openCreate() {
  editingId.value = null;
  drawerError.value = '';
  Object.assign(draft, {
    address: '',
    contactPerson: '',
    creditRating: 'A',
    email: '',
    name: '',
    phone: '',
    status: 1,
    supplierCode: '',
  });
  drawerOpen.value = true;
}

function openEdit(row: SupplierRecord) {
  editingId.value = row.id;
  drawerError.value = '';
  Object.assign(draft, {
    address: row.address ?? '',
    contactPerson: row.contactPerson ?? '',
    creditRating: row.creditRating ?? 'A',
    email: row.email ?? '',
    name: row.name,
    phone: row.phone ?? '',
    status: row.status ?? 1,
    supplierCode: row.supplierCode,
  });
  drawerOpen.value = true;
}

async function save() {
  if (!draft.supplierCode.trim() || !draft.name.trim()) {
    drawerError.value = '请填写供应商编码与供应商名称';
    return;
  }
  saving.value = true;
  drawerError.value = '';
  try {
    const payload = {
      address: draft.address.trim() || undefined,
      contactPerson: draft.contactPerson.trim() || undefined,
      creditRating: draft.creditRating,
      email: draft.email.trim() || undefined,
      name: draft.name.trim(),
      phone: draft.phone.trim() || undefined,
      status: draft.status,
      supplierCode: draft.supplierCode.trim(),
    };
    if (editingId.value == null) {
      await createSupplier(payload);
      message.success('供应商已创建');
    } else {
      await updateSupplier(editingId.value, payload);
      message.success('供应商已更新');
    }
    drawerOpen.value = false;
    await refresh(currentPage.value);
  } catch (cause) {
    drawerError.value = cause instanceof Error ? cause.message : '保存供应商失败';
  } finally {
    saving.value = false;
  }
}

function handleDelete(row: SupplierRecord) {
  Modal.confirm({
    content: `确定删除供应商「${row.name}」（${row.supplierCode}）吗？`,
    okType: 'danger',
    title: '确认删除供应商',
    async onOk() {
      try {
        await deleteSupplier(row.id);
        message.success('供应商已删除');
        await refresh(currentPage.value);
      } catch (cause) {
        message.error(cause instanceof Error ? cause.message : '删除失败');
      }
    },
  });
}

onMounted(() => {
  void refresh(1);
});
</script>

<template>
  <Page description="维护消防器材采购合作供应商档案、信用评级与合作状态" title="供应商管理">
    <a-alert v-if="error" :message="error" class="mb-4" closable show-icon type="error" />

    <a-card class="mb-4" size="small">
      <div class="flex flex-wrap items-center justify-between gap-3">
        <a-space wrap>
          <a-input
            v-model:value="filters.name"
            allow-clear
            placeholder="搜索供应商名称"
            style="width: 220px"
            @press-enter="refresh(1)"
          />
          <a-select
            v-model:value="filters.status"
            allow-clear
            placeholder="合作状态"
            style="width: 125px"
            @change="refresh(1)"
          >
            <a-select-option :value="1">合作中</a-select-option>
            <a-select-option :value="3">审核中</a-select-option>
            <a-select-option :value="2">已终止</a-select-option>
          </a-select>
          <a-select
            v-model:value="filters.creditRating"
            allow-clear
            placeholder="信用评级"
            style="width: 120px"
            @change="refresh(1)"
          >
            <a-select-option value="A">A - 优秀</a-select-option>
            <a-select-option value="B">B - 良好</a-select-option>
            <a-select-option value="C">C - 一般</a-select-option>
            <a-select-option value="D">D - 较差</a-select-option>
          </a-select>
          <a-button :loading="loading" @click="refresh(1)">查询</a-button>
        </a-space>

        <a-button type="primary" @click="openCreate">新增供应商</a-button>
      </div>
    </a-card>

    <a-card>
      <a-table
        :columns="columns"
        :data-source="rows"
        :loading="loading"
        :pagination="{
          current: currentPage,
          pageSize,
          total,
          showSizeChanger: true,
          showTotal: (t: number) => `共 ${t} 家`,
        }"
        :scroll="{ x: 960 }"
        row-key="id"
        size="middle"
        @change="(p: any) => { pageSize = p.pageSize || 10; refresh(p.current || 1); }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'creditRating'">
            <a-tag v-if="record.creditRating" :color="RATING_COLOR[record.creditRating] || 'default'">
              {{ record.creditRating }} 级
            </a-tag>
            <span v-else class="text-muted-foreground">—</span>
          </template>
          <template v-else-if="column.key === 'status'">
            <a-tag :color="STATUS_META[record.status ?? 1]?.color || 'default'">
              {{ STATUS_META[record.status ?? 1]?.label || record.status }}
            </a-tag>
          </template>
          <template v-else-if="column.key === 'actions'">
            <a-space size="small">
              <a-button size="small" type="link" @click="openEdit(record as SupplierRecord)">编辑</a-button>
              <a-button danger size="small" type="link" @click="handleDelete(record as SupplierRecord)">
                删除
              </a-button>
            </a-space>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-drawer
      v-model:open="drawerOpen"
      :title="editingId == null ? '新增供应商' : '编辑供应商'"
      width="460"
    >
      <a-alert v-if="drawerError" :message="drawerError" class="mb-3" show-icon type="error" />
      <a-form layout="vertical">
        <a-form-item label="供应商编码" required>
          <a-input v-model:value="draft.supplierCode" :maxlength="50" placeholder="例如：SUP-002" />
        </a-form-item>
        <a-form-item label="供应商名称" required>
          <a-input v-model:value="draft.name" :maxlength="120" placeholder="例如：华安消防器材有限公司" />
        </a-form-item>
        <div class="grid grid-cols-1 gap-3 md:grid-cols-2">
          <a-form-item label="联系人">
            <a-input v-model:value="draft.contactPerson" :maxlength="50" />
          </a-form-item>
          <a-form-item label="联系电话">
            <a-input v-model:value="draft.phone" :maxlength="30" />
          </a-form-item>
        </div>
        <a-form-item label="联系邮箱">
          <a-input v-model:value="draft.email" :maxlength="100" placeholder="选填" />
        </a-form-item>
        <div class="grid grid-cols-1 gap-3 md:grid-cols-2">
          <a-form-item label="信用评级">
            <a-select v-model:value="draft.creditRating">
              <a-select-option value="A">A - 优秀</a-select-option>
              <a-select-option value="B">B - 良好</a-select-option>
              <a-select-option value="C">C - 一般</a-select-option>
              <a-select-option value="D">D - 较差</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item label="合作状态">
            <a-select v-model:value="draft.status">
              <a-select-option :value="1">合作中</a-select-option>
              <a-select-option :value="3">审核中</a-select-option>
              <a-select-option :value="2">已终止</a-select-option>
            </a-select>
          </a-form-item>
        </div>
        <a-form-item label="详细地址">
          <a-textarea v-model:value="draft.address" :maxlength="200" :rows="2" />
        </a-form-item>
      </a-form>
      <template #footer>
        <div class="flex justify-end gap-2">
          <a-button @click="drawerOpen = false">取消</a-button>
          <a-button :loading="saving" type="primary" @click="save">保存</a-button>
        </div>
      </template>
    </a-drawer>
  </Page>
</template>
