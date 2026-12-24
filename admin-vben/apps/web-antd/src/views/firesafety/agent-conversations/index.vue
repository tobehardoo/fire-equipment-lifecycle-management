<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue';

import { Page } from '@vben/common-ui';

import {
  Button,
  Card,
  Drawer,
  Input,
  message,
  Popconfirm,
  Select,
  Space,
  Table,
  Tag,
  TypographyText,
} from 'ant-design-vue';

interface AdminSessionRow {
  archived: boolean;
  archived_at: null | string;
  created_at: string;
  message_count: number;
  thread_id: string;
  title: string;
  updated_at: string;
  user_id: string;
  username?: null | string;
}

interface SessionMessage {
  args?: string;
  content?: string;
  created_at?: string;
  id: string;
  role: 'assistant' | 'delegation' | 'tool' | 'user' | string;
  text?: string;
  tool_name?: string;
  tool_status?: string;
}

const loading = ref(false);
const rows = ref<AdminSessionRow[]>([]);
const filters = reactive({
  archived: 'all' as 'all' | 'false' | 'true',
  q: '',
  userId: '',
});

const drawerOpen = ref(false);
const detailLoading = ref(false);
const activeSession = ref<AdminSessionRow | null>(null);
const detailMessages = ref<SessionMessage[]>([]);

const columns = [
  { dataIndex: 'title', key: 'title', title: '会话标题', ellipsis: true },
  { dataIndex: 'user_id', key: 'user_id', title: '所属用户', width: 140 },
  {
    dataIndex: 'message_count',
    key: 'message_count',
    title: '消息数',
    width: 90,
  },
  { dataIndex: 'archived', key: 'archived', title: '状态', width: 100 },
  { dataIndex: 'updated_at', key: 'updated_at', title: '最近更新', width: 180 },
  { key: 'actions', title: '操作', width: 220 },
];

function formatTime(value?: null | string) {
  if (!value) return '-';
  const date = new Date(value);
  return Number.isNaN(date.getTime())
    ? value
    : date.toLocaleString('zh-CN', { hour12: false });
}

function rowKey(record: AdminSessionRow) {
  return `${record.user_id}:${record.thread_id}`;
}

async function requestJson<T>(url: string, init?: RequestInit): Promise<T> {
  const response = await fetch(url, { credentials: 'include', ...init });
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new Error(body.detail || `请求失败 (${response.status})`);
  }
  return response.json() as Promise<T>;
}

async function fetchList() {
  loading.value = true;
  try {
    const params = new URLSearchParams({ include_message_counts: 'true' });
    if (filters.userId.trim()) params.set('user_id', filters.userId.trim());
    if (filters.q.trim()) params.set('q', filters.q.trim());
    if (filters.archived !== 'all') params.set('archived', filters.archived);
    const data = await requestJson<{ sessions: AdminSessionRow[] }>(
      `/history/admin/sessions?${params.toString()}`,
    );
    rows.value = data.sessions ?? [];
  } catch (error) {
    message.error(error instanceof Error ? error.message : '加载对话记录失败');
  } finally {
    loading.value = false;
  }
}

async function openDetail(row: AdminSessionRow) {
  activeSession.value = row;
  detailMessages.value = [];
  drawerOpen.value = true;
  detailLoading.value = true;
  try {
    const data = await requestJson<{ messages: SessionMessage[] }>(
      `/history/admin/sessions/${encodeURIComponent(row.user_id)}/${encodeURIComponent(row.thread_id)}/messages`,
    );
    detailMessages.value = data.messages ?? [];
  } catch (error) {
    message.error(error instanceof Error ? error.message : '读取消息详情失败');
  } finally {
    detailLoading.value = false;
  }
}

async function toggleArchive(row: AdminSessionRow, archived: boolean) {
  try {
    await requestJson(
      `/history/admin/sessions/${encodeURIComponent(row.user_id)}/${encodeURIComponent(row.thread_id)}/archive`,
      {
        body: JSON.stringify({ archived }),
        headers: { 'Content-Type': 'application/json' },
        method: 'PATCH',
      },
    );
    message.success(archived ? '已归档会话' : '已恢复会话');
    await fetchList();
  } catch (error) {
    message.error(error instanceof Error ? error.message : '更新状态失败');
  }
}

async function hardDelete(row: AdminSessionRow) {
  try {
    await requestJson(
      `/history/admin/sessions/${encodeURIComponent(row.user_id)}/${encodeURIComponent(row.thread_id)}`,
      { method: 'DELETE' },
    );
    message.success('已彻底删除会话');
    if (
      activeSession.value?.user_id === row.user_id
      && activeSession.value?.thread_id === row.thread_id
    ) {
      drawerOpen.value = false;
      activeSession.value = null;
    }
    await fetchList();
  } catch (error) {
    message.error(error instanceof Error ? error.message : '彻底删除失败');
  }
}

function resetFilters() {
  filters.userId = '';
  filters.q = '';
  filters.archived = 'all';
  void fetchList();
}

onMounted(() => {
  void fetchList();
});
</script>

<template>
  <Page
    description="仅平台管理员可见：跨用户查看智能助手对话与工具调用摘要，支持恢复已归档会话或二次确认彻底删除。"
    title="智能助手对话记录"
  >
    <Card class="mb-4" :bordered="false">
      <Space wrap>
        <Input
          v-model:value="filters.q"
          allow-clear
          placeholder="搜索标题 / 会话ID / 用户ID"
          style="width: 240px"
          @press-enter="fetchList"
        />
        <Input
          v-model:value="filters.userId"
          allow-clear
          placeholder="按用户ID筛选"
          style="width: 160px"
          @press-enter="fetchList"
        />
        <Select v-model:value="filters.archived" style="width: 140px">
          <Select.Option value="all">全部状态</Select.Option>
          <Select.Option value="false">进行中</Select.Option>
          <Select.Option value="true">已归档</Select.Option>
        </Select>
        <Button type="primary" :loading="loading" @click="fetchList">查询</Button>
        <Button @click="resetFilters">重置</Button>
      </Space>
    </Card>

    <Card :bordered="false">
      <Table
        :columns="columns"
        :data-source="rows"
        :loading="loading"
        :pagination="{ pageSize: 15, showSizeChanger: false }"
        :row-key="rowKey"
        size="middle"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'archived'">
            <Tag :color="record.archived ? 'default' : 'blue'">
              {{ record.archived ? '已归档' : '进行中' }}
            </Tag>
          </template>
          <template v-else-if="column.key === 'updated_at'">
            {{ formatTime(record.updated_at) }}
          </template>
          <template v-else-if="column.key === 'actions'">
            <Space size="small">
              <Button size="small" type="link" @click="openDetail(record as AdminSessionRow)">
                查看详情
              </Button>
              <Button
                v-if="record.archived"
                size="small"
                type="link"
                @click="toggleArchive(record as AdminSessionRow, false)"
              >
                恢复
              </Button>
              <Button
                v-else
                size="small"
                type="link"
                @click="toggleArchive(record as AdminSessionRow, true)"
              >
                归档
              </Button>
              <Popconfirm
                cancel-text="取消"
                ok-text="确认彻底删除"
                ok-type="danger"
                title="此操作将物理清除该会话的全部历史消息，不可恢复，是否继续？"
                @confirm="hardDelete(record as AdminSessionRow)"
              >
                <Button danger size="small" type="link">彻底删除</Button>
              </Popconfirm>
            </Space>
          </template>
        </template>
      </Table>
    </Card>

    <Drawer
      v-model:open="drawerOpen"
      :title="activeSession ? `${activeSession.title} (${activeSession.user_id})` : '对话详情'"
      :width="680"
    >
      <div v-if="detailLoading" class="py-8 text-center text-gray-500">
        正在加载消息记录…
      </div>
      <div v-else-if="detailMessages.length === 0" class="py-8 text-center text-gray-500">
        暂无消息记录
      </div>
      <div v-else class="flex flex-col gap-3">
        <div
          v-for="msg in detailMessages"
          :key="msg.id"
          class="rounded-md border border-gray-200 p-3 dark:border-gray-700"
        >
          <div class="mb-1 flex items-center gap-2 text-xs text-gray-500">
            <Tag :color="msg.role === 'user' ? 'blue' : msg.role === 'assistant' ? 'green' : 'orange'">
              {{ msg.role }}
            </Tag>
            <span v-if="msg.tool_name">{{ msg.tool_name }}</span>
            <span v-if="msg.tool_status">({{ msg.tool_status }})</span>
          </div>
          <TypographyText v-if="msg.content" class="whitespace-pre-wrap text-sm">
            {{ msg.content }}
          </TypographyText>
          <details v-if="msg.args || msg.text" class="mt-2 text-xs">
            <summary class="cursor-pointer text-gray-500">展开工具参数与结果</summary>
            <pre v-if="msg.args" class="mt-1 overflow-x-auto rounded bg-gray-50 p-2 dark:bg-gray-900">{{ msg.args }}</pre>
            <pre v-if="msg.text" class="mt-1 overflow-x-auto rounded bg-gray-50 p-2 dark:bg-gray-900">{{ msg.text }}</pre>
          </details>
        </div>
      </div>
    </Drawer>
  </Page>
</template>
