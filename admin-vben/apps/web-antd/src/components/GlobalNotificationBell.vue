<script lang="ts" setup>
import type { NotificationItem } from '@vben/layouts';

import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';

import { Notification } from '@vben/layouts';

import { useRole } from '@legacy-admin/hooks/useRole';

import { fetchScopedLedger } from '#/api/firesafety/equipment';
import { fetchFacilityStageCounts } from '#/api/firesafety/facility';
import { fetchScopedRemediations, fetchScopedTodoCount } from '#/api/firesafety/inspection';
import { fetchScopedRequests } from '#/api/firesafety/purchase';

const router = useRouter();
const { can } = useRole();

const rawItems = ref<NotificationItem[]>([]);
const readIds = ref<Set<number | string>>(new Set());
const clearedIds = ref<Set<number | string>>(new Set());
let timer: ReturnType<typeof setInterval> | undefined;

const notifications = computed<NotificationItem[]>(() =>
  rawItems.value
    .filter((item) => !clearedIds.value.has(item.id))
    .map((item) => ({
      ...item,
      isRead: readIds.value.has(item.id),
    })),
);

const hasUnread = computed(() => notifications.value.some((n) => !n.isRead));

async function refreshNotifications() {
  const nowLabel = new Date().toLocaleTimeString('zh-CN', {
    hour: '2-digit',
    minute: '2-digit',
  });
  const next: NotificationItem[] = [];

  const [overRes, todoCount, reqRes, revRes, facCounts] = await Promise.all([
    can('equipment.view')
      ? fetchScopedLedger({ current: 1, riskLevel: 'over', size: 1 }).catch(() => null)
      : Promise.resolve(null),
    can('todo.view')
      ? fetchScopedTodoCount({}).catch(() => 0)
      : Promise.resolve(0),
    can('request.approve')
      ? fetchScopedRequests({ current: 1, size: 1, status: 10 }).catch(() => null)
      : Promise.resolve(null),
    can('remediation.review')
      ? fetchScopedRemediations({ current: 1, size: 1, status: 'REVIEW' }).catch(() => null)
      : Promise.resolve(null),
    can('facility.view')
      ? fetchFacilityStageCounts({}).catch(() => null)
      : Promise.resolve(null),
  ]);

  if (overRes && (overRes.total ?? 0) > 0) {
    next.push({
      avatar: '',
      date: nowLabel,
      id: `overdue-equipment:${overRes.total}`,
      link: '/equipment',
      message: `共 ${overRes.total} 台器材检验或维保已超期，请及时处理`,
      query: { riskLevel: 'over' },
      title: '超期器材预警',
    });
  }
  if (todoCount > 0) {
    next.push({
      avatar: '',
      date: nowLabel,
      id: `pending-todos:${todoCount}`,
      link: '/inspection-workbench',
      message: `当前有 ${todoCount} 项巡检/维保待办尚未处置`,
      query: { stage: 'todo' },
      title: '待处理待办',
    });
  }
  if (reqRes && (reqRes.total ?? 0) > 0) {
    next.push({
      avatar: '',
      date: nowLabel,
      id: `pending-purchase:${reqRes.total}`,
      link: '/purchase-workbench',
      message: `有 ${reqRes.total} 笔采购申请等待审批`,
      query: { stage: 'pending' },
      title: '待审批采购',
    });
  }
  if (revRes && (revRes.total ?? 0) > 0) {
    next.push({
      avatar: '',
      date: nowLabel,
      id: `pending-remediation-review:${revRes.total}`,
      link: '/inspection-workbench',
      message: `有 ${revRes.total} 项巡检整改已提交复验，等待复核确认`,
      query: { stage: 'review' },
      title: '待复核整改',
    });
  }
  if (facCounts) {
    const urgentFac = (facCounts.INTAKE ?? 0) + (facCounts.WORK ?? 0);
    if (urgentFac > 0) {
      next.push({
        avatar: '',
        date: nowLabel,
        id: `urgent-facility:${urgentFac}`,
        link: '/facility-operations',
        message: `有 ${urgentFac} 项消防设施停用事项处于待核实或复验阶段`,
        title: '设施运行预警',
      });
    }
  }

  rawItems.value = next;
}

function handleClick(item: NotificationItem) {
  readIds.value = new Set([...readIds.value, item.id]);
  if (item.link) {
    void router.push({ path: item.link, query: item.query });
  }
}

function handleRead(item: NotificationItem) {
  readIds.value = new Set([...readIds.value, item.id]);
}

function handleRemove(item: NotificationItem) {
  clearedIds.value = new Set([...clearedIds.value, item.id]);
}

function handleMakeAll() {
  readIds.value = new Set(notifications.value.map((n) => n.id));
}

function handleClear() {
  clearedIds.value = new Set(rawItems.value.map((n) => n.id));
}

function handleViewAll() {
  clearedIds.value = new Set();
  void refreshNotifications();
  void router.push('/dashboard');
}

onMounted(() => {
  void refreshNotifications();
  timer = setInterval(() => {
    void refreshNotifications();
  }, 120_000);
});

onBeforeUnmount(() => {
  if (timer) clearInterval(timer);
});
</script>

<template>
  <Notification
    :dot="hasUnread"
    :notifications="notifications"
    @clear="handleClear"
    @make-all="handleMakeAll"
    @on-click="handleClick"
    @read="handleRead"
    @remove="handleRemove"
    @view-all="handleViewAll"
  />
</template>
