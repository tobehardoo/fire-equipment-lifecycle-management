<script lang="ts" setup>
import type { VbenFormSchema } from '@vben/common-ui';

import { computed } from 'vue';

import { AuthenticationLogin, z } from '@vben/common-ui';
import { $t } from '@vben/locales';

import { useAuthStore } from '#/store';

defineOptions({ name: 'Login' });

const authStore = useAuthStore();
const autoFillDev = import.meta.env.DEV && import.meta.env.VITE_DEV_AUTOFILL === 'true';

const formSchema = computed((): VbenFormSchema[] => {
  return [
    {
      component: 'VbenInput',
      componentProps: {
        placeholder: '请输入账号',
      },
      defaultValue: autoFillDev ? 'admin' : '',
      fieldName: 'username',
      label: $t('authentication.username'),
      rules: z.string().min(1, { message: '请输入账号' }),
    },
    {
      component: 'VbenInputPassword',
      componentProps: {
        placeholder: '请输入密码',
      },
      defaultValue: autoFillDev ? 'admin' : '',
      fieldName: 'password',
      label: $t('authentication.password'),
      rules: z.string().min(1, { message: '请输入密码' }),
    },
  ];
});
</script>

<template>
  <AuthenticationLogin
    :form-schema="formSchema"
    :loading="authStore.loginLoading"
    :show-code-login="false"
    :show-forget-password="false"
    :show-qrcode-login="false"
    :show-register="false"
    :show-third-party-login="false"
    sub-title="全生命周期台账 · 巡检维保 · 安全合规系统"
    title="消防器材管理后台"
    @submit="authStore.authLogin"
  />
</template>
