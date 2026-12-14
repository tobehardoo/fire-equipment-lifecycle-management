<script lang="ts" setup>
import { computed, reactive, ref, watch } from 'vue';

import { AuthenticationLoginExpiredModal } from '@vben/common-ui';
import { useWatermark } from '@vben/hooks';
import {
  BasicLayout,
  LockScreen,
  UserDropdown,
} from '@vben/layouts';
import { preferences, usePreferences } from '@vben/preferences';
import { useAccessStore, useUserStore } from '@vben/stores';
import { message } from 'ant-design-vue';

import GlobalEquipmentSearch from '#/components/GlobalEquipmentSearch.vue';
import GlobalNotificationBell from '#/components/GlobalNotificationBell.vue';
import { useAuthStore } from '#/store';
import LoginForm from '#/views/_core/authentication/login.vue';

const userStore = useUserStore();
const authStore = useAuthStore();
const accessStore = useAccessStore();
const { destroyWatermark, updateWatermark } = useWatermark();
const { isDark } = usePreferences();

const pwdModalOpen = ref(false);
const pwdSaving = ref(false);
const pwdError = ref('');
const pwdForm = reactive({
  confirmPassword: '',
  currentPassword: '',
  newPassword: '',
});

const userMenus = computed(() => [
  {
    handler: () => {
      pwdError.value = '';
      pwdForm.currentPassword = '';
      pwdForm.newPassword = '';
      pwdForm.confirmPassword = '';
      pwdModalOpen.value = true;
    },
    text: '修改密码',
  },
]);

async function submitChangePassword() {
  pwdError.value = '';
  if (!pwdForm.currentPassword) {
    pwdError.value = '请输入原密码';
    return;
  }
  if (pwdForm.newPassword.length < 8 || pwdForm.newPassword.length > 64) {
    pwdError.value = '新密码长度须为 8–64 位';
    return;
  }
  if (pwdForm.newPassword !== pwdForm.confirmPassword) {
    pwdError.value = '两次输入的新密码不一致';
    return;
  }
  pwdSaving.value = true;
  try {
    const res = await fetch('/auth/change-password', {
      body: JSON.stringify({
        current_password: pwdForm.currentPassword,
        new_password: pwdForm.newPassword,
      }),
      credentials: 'include',
      headers: { 'Content-Type': 'application/json' },
      method: 'POST',
    });
    if (!res.ok) {
      const payload = await res.json().catch(() => ({}));
      throw new Error(payload.detail || '修改密码失败');
    }
    message.success('密码修改成功');
    pwdModalOpen.value = false;
  } catch (cause) {
    pwdError.value = cause instanceof Error ? cause.message : '修改密码失败';
  } finally {
    pwdSaving.value = false;
  }
}

const avatar = computed(() => {
  return userStore.userInfo?.avatar ?? preferences.app.defaultAvatar;
});

const userDescription = computed(() => {
  const info = userStore.userInfo;
  if (!info) return '';
  const parts = [info.username, info.desc].filter(Boolean);
  return parts.join(' · ');
});

async function handleLogout() {
  await authStore.logout(false);
}

watch(
  () => ({
    enable: preferences.app.watermark,
    content: preferences.app.watermarkContent,
    isDark: isDark.value,
  }),
  async ({ enable, content, isDark: isDarkValue }) => {
    if (enable) {
      const watermarkColor = isDarkValue
        ? 'rgba(255, 255, 255, 0.12)'
        : 'rgba(0, 0, 0, 0.12)';

      await updateWatermark({
        advancedStyle: {
          colorStops: [
            {
              color: watermarkColor,
              offset: 0,
            },
            {
              color: watermarkColor,
              offset: 1,
            },
          ],
          type: 'linear',
        },
        content:
          content ||
          `${userStore.userInfo?.username} - ${userStore.userInfo?.realName}`,
      });
    } else {
      destroyWatermark();
    }
  },
  {
    immediate: true,
  },
);
</script>

<template>
  <BasicLayout
    :avatar
    :text="userStore.userInfo?.realName"
    @clear-preferences-and-logout="handleLogout"
    @logout="handleLogout"
  >
    <template #header-right-1>
      <GlobalEquipmentSearch />
    </template>
    <template #notification>
      <GlobalNotificationBell />
    </template>
    <template #user-dropdown>
      <UserDropdown
        :avatar
        :description="userDescription"
        :menus="userMenus"
        :text="userStore.userInfo?.realName"
        @clear-preferences-and-logout="handleLogout"
        @logout="handleLogout"
      />
    </template>
    <template #extra>
      <AuthenticationLoginExpiredModal
        v-model:open="accessStore.loginExpired"
        :avatar
      >
        <LoginForm />
      </AuthenticationLoginExpiredModal>
      <a-modal
        v-model:open="pwdModalOpen"
        :confirm-loading="pwdSaving"
        title="修改登录密码"
        @ok="submitChangePassword"
      >
        <a-alert v-if="pwdError" :message="pwdError" class="mb-3" show-icon type="error" />
        <a-form layout="vertical">
          <a-form-item label="当前密码" required>
            <a-input-password v-model:value="pwdForm.currentPassword" placeholder="请输入当前密码" />
          </a-form-item>
          <a-form-item label="新密码（8–64 位）" required>
            <a-input-password v-model:value="pwdForm.newPassword" placeholder="请输入新密码" />
          </a-form-item>
          <a-form-item label="确认新密码" required>
            <a-input-password v-model:value="pwdForm.confirmPassword" placeholder="请再次输入新密码" />
          </a-form-item>
        </a-form>
      </a-modal>
    </template>
    <template #lock-screen>
      <LockScreen :avatar @to-login="handleLogout" />
    </template>
  </BasicLayout>
</template>
