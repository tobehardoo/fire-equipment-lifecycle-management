<script lang="ts" setup>
import { computed, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';

import { useUserStore } from '@vben/stores';
import { message } from 'ant-design-vue';

import { useAuthStore } from '#/store';

import {
  decodeEquipmentLabel,
  equipmentLabelUrl,
  lookupMobileAsset,
  submitMobileInspection,
  type MobileLookup,
} from '@legacy-admin/api/enterprise';
import { useRole } from '@legacy-admin/hooks/useRole';
import { LIFECYCLE_STATUS_LABELS } from '@shared/src/risk';

import { getIneligibleReason } from '#/views/firesafety/inspection/inspectionHelpers';

defineOptions({ name: 'MobileInspectionPage' });

const route = useRoute();
const router = useRouter();
const userStore = useUserStore();
const authStore = useAuthStore();

const answeredCount = computed(() => answers.value.filter((a) => a !== null).length);

function markAllPassed() {
  answers.value = answers.value.map(() => true);
}

function resetForNextScan() {
  equipmentNoInput.value = '';
  lookup.value = null;
  success.value = '';
  error.value = '';
  remediationId.value = undefined;
  note.value = '';
  photo.value = null;
}

function goBackWorkbench() {
  if (window.history.length > 1) {
    router.back();
  } else {
    void router.push('/inspection-workbench');
  }
}
const { canAt } = useRole();

const equipmentNoInput = ref('');
const lookup = ref<MobileLookup | null>(null);
const answers = ref<(boolean | null)[]>([]);
const note = ref('');
const photo = ref<File | null>(null);
const error = ref('');
const success = ref('');
const remediationId = ref<number>();
const showLabel = ref(false);
const loading = ref(false);
const submitting = ref(false);
const submissionKey = ref('');
let currentLookup = 0;

const ineligibleReason = computed(() => {
  if (!lookup.value) return null;
  return getIneligibleReason(
    lookup.value.asset,
    canAt('inspection.submit', lookup.value.asset.locationId ?? null),
  );
});

const eligible = computed(() => Boolean(lookup.value && ineligibleReason.value == null));
const hasFailed = computed(() => answers.value.includes(false));
const canSubmit = computed(
  () =>
    eligible.value &&
    !submitting.value &&
    answers.value.every((a) => a !== null) &&
    (!hasFailed.value || note.value.trim().length > 0),
);

async function runLookup(action: () => Promise<MobileLookup>) {
  const seq = ++currentLookup;
  lookup.value = null;
  showLabel.value = false;
  error.value = '';
  success.value = '';
  remediationId.value = undefined;
  loading.value = true;
  try {
    const result = await action();
    if (seq !== currentLookup) return;
    lookup.value = result;
    equipmentNoInput.value = result.asset.equipmentNo;
    answers.value = result.checklist.map(() => null);
    note.value = '';
    photo.value = null;
    submissionKey.value =
      typeof crypto.randomUUID === 'function'
        ? crypto.randomUUID()
        : Array.from(crypto.getRandomValues(new Uint8Array(16)), (b) =>
            b.toString(16).padStart(2, '0'),
          ).join('');
  } catch (cause) {
    if (seq === currentLookup) {
      error.value = cause instanceof Error ? cause.message : '无法打开巡检器材';
    }
  } finally {
    if (seq === currentLookup) {
      loading.value = false;
    }
  }
}

function findNumber() {
  const code = equipmentNoInput.value.trim();
  if (code) void runLookup(() => lookupMobileAsset(code));
}

function scanQrFile(event: Event) {
  const input = event.currentTarget as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) return;
  if (file.size > 8 * 1024 * 1024) {
    error.value = '二维码图片不能超过 8 MB';
    return;
  }
  void runLookup(() => decodeEquipmentLabel(file));
}

function selectPhoto(event: Event) {
  const input = event.currentTarget as HTMLInputElement;
  const file = input.files?.[0] ?? null;
  if (file && (file.size > 15 * 1024 * 1024 || !['image/jpeg', 'image/png'].includes(file.type))) {
    error.value = '请选择 15 MB 以内的 JPEG 或 PNG 照片';
    photo.value = null;
    input.value = '';
    return;
  }
  error.value = '';
  photo.value = file;
}

async function readCompressedPhoto(file: File): Promise<string> {
  let target: Blob = file;
  if (file.size > 2 * 1024 * 1024) {
    const image = await createImageBitmap(file);
    try {
      const scale = Math.min(1, 1600 / Math.max(image.width, image.height));
      const canvas = document.createElement('canvas');
      canvas.width = Math.max(1, Math.round(image.width * scale));
      canvas.height = Math.max(1, Math.round(image.height * scale));
      const ctx = canvas.getContext('2d');
      if (!ctx) throw new Error('无法压缩照片，请选择较小图片');
      ctx.drawImage(image, 0, 0, canvas.width, canvas.height);
      const blob = await new Promise<Blob | null>((resolve) =>
        canvas.toBlob(resolve, 'image/jpeg', 0.8),
      );
      if (!blob || blob.size > 2 * 1024 * 1024) {
        throw new Error('无法将照片压缩至 2 MB 以内，请重新拍摄');
      }
      target = blob;
    } finally {
      image.close();
    }
  }
  return new Promise<string>((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result).split(',', 2)[1] ?? '');
    reader.onerror = () => reject(new Error('无法读取照片'));
    reader.readAsDataURL(target);
  });
}

async function submit() {
  if (!lookup.value || !canSubmit.value) return;
  submitting.value = true;
  error.value = '';
  try {
    const photoBase64 = photo.value ? await readCompressedPhoto(photo.value) : undefined;
    const saved = await submitMobileInspection({
      anomalyDescription: hasFailed.value ? note.value.trim() : '',
      answers: lookup.value.checklist.map((label, i) => ({
        label,
        passed: Boolean(answers.value[i]),
      })),
      itemId: lookup.value.asset.id,
      photoBase64,
      submissionKey: submissionKey.value,
    });
    remediationId.value = saved.remediationId ?? undefined;
    success.value = saved.remediationId
      ? `巡检异常已提交，并自动登记整改单 #${saved.remediationId}`
      : '巡检已提交，记录已同步至台账';
    message.success(success.value);
    try {
      const refreshed = await lookupMobileAsset(lookup.value.asset.equipmentNo);
      lookup.value = refreshed;
    } catch {
      // 提交已落库，弱网下刷新最新快照失败不应覆盖成功提示
    }
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '提交巡检失败';
  } finally {
    submitting.value = false;
  }
}

watch(
  () => route.query.equipmentNo,
  (val) => {
    if (typeof val === 'string' && val.trim()) {
      equipmentNoInput.value = val.trim();
      findNumber();
    }
  },
  { immediate: true },
);
</script>

<template>
  <div class="min-h-screen bg-background text-foreground">
    <!-- 紧凑独立顶栏（无后台侧栏与页签挤压） -->
    <header class="sticky top-0 z-10 flex items-center justify-between border-b border-border bg-card px-4 py-3">
      <div>
        <div class="font-semibold">现场扫码巡检</div>
        <div v-if="userStore.userInfo?.realName" class="text-xs text-muted-foreground">
          {{ userStore.userInfo.realName }}
        </div>
      </div>
      <a-space size="small">
        <a-button size="small" style="min-height: 36px" @click="goBackWorkbench">
          返回
        </a-button>
        <a-button size="small" style="min-height: 36px" @click="authStore.logout(false)">
          退出
        </a-button>
      </a-space>
    </header>

    <main class="mx-auto flex max-w-lg flex-col gap-4 p-4">
      <section aria-label="查找器材" class="rounded-xl border border-border bg-card p-4">
        <div class="mb-2 text-sm font-medium">查找器材</div>
        <div class="flex flex-col gap-2">
          <a-input
            v-model:value="equipmentNoInput"
            allow-clear
            placeholder="输入器材编号，例如 FE-2026-0001"
            size="large"
            @press-enter="findNumber"
          />
          <div class="grid grid-cols-2 gap-2">
            <a-button :loading="loading" size="large" style="min-height: 44px" type="primary" @click="findNumber">
              查找器材
            </a-button>
            <label
              class="field-camera flex min-h-[44px] cursor-pointer items-center justify-center rounded-md border border-border px-3 text-sm font-medium hover:border-primary"
            >
              <span>拍摄二维码</span>
              <input accept="image/*" capture="environment" class="sr-only" type="file" @change="scanQrFile" />
            </label>
          </div>
        </div>
      </section>

      <a-alert v-if="error" :message="error" closable show-icon type="error" @close="error = ''" />
      <a-alert v-if="success" :message="success" role="status" show-icon type="success">
        <template #action>
          <a-space size="small">
            <a-button size="small" type="primary" @click="resetForNextScan">
              继续扫描下一台
            </a-button>
            <a-button
              v-if="remediationId"
              size="small"
              type="link"
              @click="router.push({ path: '/inspection-workbench', query: { stage: 'remediation', caseId: String(remediationId) } })"
            >
              查看整改
            </a-button>
          </a-space>
        </template>
      </a-alert>

      <template v-if="lookup">
        <section class="rounded-xl border border-border bg-card p-4">
          <div class="flex items-start justify-between gap-2">
            <div>
              <h2 class="text-base font-semibold">{{ lookup.asset.equipmentNo }}</h2>
              <div class="text-xs text-muted-foreground">
                {{ lookup.asset.modelName }} · {{ lookup.asset.locationName || '未绑定点位' }}
              </div>
            </div>
            <a-tag :color="lookup.asset.inspectionHold ? 'warning' : 'blue'">
              {{ LIFECYCLE_STATUS_LABELS[lookup.asset.status] || lookup.asset.status }}
            </a-tag>
          </div>

          <div class="mt-3">
            <a-button size="small" @click="showLabel = !showLabel">
              {{ showLabel ? '收起标签' : '查看二维码标签' }}
            </a-button>
            <div v-if="showLabel" class="mt-3 flex items-center gap-3">
              <img
                :alt="lookup.asset.equipmentNo"
                :src="equipmentLabelUrl(lookup.asset.equipmentNo)"
                class="h-24 w-24 rounded bg-white p-1"
              />
              <a
                :download="`${lookup.asset.equipmentNo}.png`"
                :href="equipmentLabelUrl(lookup.asset.equipmentNo)"
                class="text-xs text-primary underline"
              >
                下载 PNG 标签
              </a>
            </div>
          </div>
        </section>

        <a-alert
          v-if="ineligibleReason"
          :message="ineligibleReason"
          show-icon
          type="warning"
        />

        <section
          v-if="eligible && !success"
          class="rounded-xl border border-border bg-card p-4"
        >
          <div class="mb-3 flex items-center justify-between gap-2">
            <h2 class="m-0 text-base font-semibold">
              巡检检查项（{{ answeredCount }}/{{ lookup.checklist.length }}）
            </h2>
            <a-button size="small" @click="markAllPassed">一键全部正常</a-button>
          </div>
          <div class="flex flex-col gap-3">
            <div
              v-for="(label, index) in lookup.checklist"
              :key="label"
              class="rounded-lg border border-border p-3"
            >
              <div class="mb-2 text-sm font-medium">{{ index + 1 }}. {{ label }}</div>
              <a-radio-group v-model:value="answers[index]">
                <a-radio :value="true" style="min-height: 44px; line-height: 44px">正常</a-radio>
                <a-radio :value="false" style="min-height: 44px; line-height: 44px">异常</a-radio>
              </a-radio-group>
            </div>

            <div v-if="hasFailed">
              <div class="mb-1 text-sm font-medium text-red-500">异常说明（必填）</div>
              <a-textarea v-model:value="note" :maxlength="500" :rows="3" placeholder="请描述异常现象" />
            </div>

            <div>
              <div class="mb-1 text-xs text-muted-foreground">现场照片（JPEG/PNG，≤ 15 MB，选填）</div>
              <input accept="image/jpeg,image/png" type="file" @change="selectPhoto" />
            </div>

            <a-button
              :disabled="!canSubmit"
              :loading="submitting"
              block
              size="large"
              style="min-height: 44px"
              type="primary"
              @click="submit"
            >
              提交巡检
            </a-button>
          </div>
        </section>

        <section class="rounded-xl border border-border bg-card p-4">
          <h2 class="mb-2 text-sm font-semibold">最近扫码巡检</h2>
          <a-empty v-if="!lookup.recent.length" description="暂无历史巡检记录" />
          <div v-else class="flex flex-col gap-2">
            <div
              v-for="rec in lookup.recent"
              :key="rec.id"
              class="rounded border border-border p-2 text-xs"
            >
              <div class="flex items-center justify-between">
                <span class="font-medium">{{ rec.inspectedAt?.replace('T', ' ').slice(0, 16) }}</span>
                <a-tag :color="rec.result === 1 ? 'success' : 'error'">
                  {{ rec.result === 1 ? '正常' : '异常' }}
                </a-tag>
              </div>
            </div>
          </div>
        </section>
      </template>
    </main>
  </div>
</template>
