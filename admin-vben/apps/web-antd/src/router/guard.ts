import type { Router } from 'vue-router';

import { useAuthStore as useLegacyAuthStore } from '@legacy-admin/stores/auth';
import { LOGIN_PATH } from '@vben/constants';
import { preferences } from '@vben/preferences';
import { useAccessStore, useUserStore } from '@vben/stores';
import { resetStaticRoutes, startProgress, stopProgress } from '@vben/utils';
import { message } from 'ant-design-vue';

import { fetchSessionApi } from '#/api/core/auth';
import { fetchSpatialTree } from '#/api/firesafety/spatial';
import { accessRoutes, coreRouteNames, routes as staticRoutes } from '#/router/routes';
import { buildRegionRoutes } from '#/router/routes/regionRoutes';
import { useAuthStore } from '#/store';

import { generateAccess } from './access';
import { normalizeAccessibleMenus, resolveFirstAccessiblePath } from './guardHelpers';

/**
 * 通用守卫配置
 * @param router
 */
function setupCommonGuard(router: Router) {
  // 记录已经加载的页面
  const loadedPaths = new Set<string>();

  router.beforeEach((to) => {
    to.meta.loaded = loadedPaths.has(to.path);

    // 页面加载进度条
    if (!to.meta.loaded && preferences.transition.progress) {
      void startProgress();
    }
    return true;
  });

  router.afterEach((to) => {
    // 记录页面是否加载,如果已经加载，后续的页面切换动画等效果不在重复执行

    loadedPaths.add(to.path);

    // 关闭页面加载进度条
    if (preferences.transition.progress) {
      void stopProgress();
    }
  });
}

/**
 * 权限访问守卫配置
 * @param router
 */
function setupAccessGuard(router: Router) {
  router.beforeEach(async (to, from) => {
    const accessStore = useAccessStore();
    const userStore = useUserStore();
    const authStore = useAuthStore();

    // 基本路由，这些路由不需要进入权限拦截
    if (coreRouteNames.includes(to.name)) {
      if (to.path === LOGIN_PATH && accessStore.accessToken) {
        return decodeURIComponent(
          (to.query?.redirect as string) ||
            userStore.userInfo?.homePath ||
            preferences.app.defaultHomePath,
        );
      }
      return true;
    }

    // accessToken 检查：若尚未写入本地标记，先尝试通过 HttpOnly Cookie 恢复会话
    if (!accessStore.accessToken) {
      const session = await fetchSessionApi();
      if (session?.user_id) {
        accessStore.setAccessToken(session.user_id);
      }
    }

    if (!accessStore.accessToken) {
      // 明确声明忽略权限访问权限，则可以访问
      if (to.meta.ignoreAccess) {
        return true;
      }

      // 没有访问权限，跳转登录页面
      if (to.fullPath !== LOGIN_PATH) {
        return {
          path: LOGIN_PATH,
          // 如不需要，直接删除 query
          query:
            to.fullPath === preferences.app.defaultHomePath
              ? {}
              : { redirect: encodeURIComponent(to.fullPath) },
          // 携带当前跳转的页面，登录后重新跳转该页面
          replace: true,
        };
      }
      return to;
    }

    // 是否已经生成过动态路由
    if (accessStore.isAccessChecked) {
      return true;
    }

    // 生成路由表：若本地残留 accessToken 但服务端 Cookie 已过期，安全清理并回登录页
    let userInfo = userStore.userInfo;
    if (!userInfo) {
      try {
        userInfo = await authStore.fetchUserInfo();
      } catch {
        useLegacyAuthStore().$reset();
        accessStore.setAccessToken(null);
        accessStore.setAccessCodes([]);
        accessStore.setIsAccessChecked(false);
        userStore.setUserInfo(null);
        return {
          path: LOGIN_PATH,
          query:
            to.fullPath === preferences.app.defaultHomePath
              ? {}
              : { redirect: encodeURIComponent(to.fullPath) },
          replace: true,
        };
      }
    }
    const userRoles = userInfo.roles ?? [];
    accessStore.setAccessCodes(userRoles);

    // 读取空间片区树，动态生成与总览/基础配置/组织管理平级的片区菜单
    let regionRoutes: typeof accessRoutes = [];
    try {
      const regions = await fetchSpatialTree(false);
      regionRoutes = buildRegionRoutes(regions);
    } catch {
      regionRoutes = [];
      message.warning('空间片区菜单加载失败，可稍后刷新页面重试');
    }

    // 生成菜单和路由
    const { accessibleMenus, accessibleRoutes } = await generateAccess({
      roles: userRoles,
      router,
      // 则会在菜单中显示，但是访问会被重定向到403
      routes: [...accessRoutes, ...regionRoutes],
    });

    const cleanMenus = normalizeAccessibleMenus(accessibleMenus);
    const safeHome = resolveFirstAccessiblePath(
      accessibleRoutes,
      userInfo.homePath || preferences.app.defaultHomePath,
    );
    if (safeHome !== userInfo.homePath) {
      userStore.setUserInfo({ ...userInfo, homePath: safeHome });
    }

    // 保存菜单信息和路由信息
    accessStore.setAccessMenus(cleanMenus);
    accessStore.setAccessRoutes(accessibleRoutes);
    accessStore.setIsAccessChecked(true);
    const redirectPath = (from.query.redirect ??
      (to.path === preferences.app.defaultHomePath || to.path === '/'
        ? safeHome
        : to.fullPath)) as string;

    return {
      ...router.resolve(decodeURIComponent(redirectPath)),
      replace: true,
    };
  });
}

/**
 * 空间架构变更后刷新动态片区菜单与路由（先移除旧动态路由，防止已停用片区路由残留）
 */
async function refreshDynamicRegionMenus(router: Router) {
  const userStore = useUserStore();
  const accessStore = useAccessStore();
  const userRoles = userStore.userInfo?.roles ?? [];
  let regionRoutes: typeof accessRoutes = [];
  try {
    const regions = await fetchSpatialTree(false);
    regionRoutes = buildRegionRoutes(regions);
  } catch {
    regionRoutes = [];
    message.warning('空间片区菜单刷新失败，请稍后重试');
  }
  resetStaticRoutes(router, staticRoutes);
  const { accessibleMenus, accessibleRoutes } = await generateAccess({
    roles: userRoles,
    router,
    routes: [...accessRoutes, ...regionRoutes],
  });
  const cleanMenus = normalizeAccessibleMenus(accessibleMenus);
  const safeHome = resolveFirstAccessiblePath(
    accessibleRoutes,
    userStore.userInfo?.homePath || preferences.app.defaultHomePath,
  );
  accessStore.setAccessMenus(cleanMenus);
  accessStore.setAccessRoutes(accessibleRoutes);

  // 若当前停留的片区已被停用，安全退回首页
  const current = router.currentRoute.value;
  const resolved = router.resolve(current.fullPath);
  if (!resolved.matched.length || resolved.name === 'FallbackNotFound') {
    await router.replace(safeHome);
  }
}

/**
 * 项目守卫配置
 * @param router
 */
function createRouterGuard(router: Router) {
  /** 通用 */
  setupCommonGuard(router);
  /** 权限访问 */
  setupAccessGuard(router);
}

export { createRouterGuard, refreshDynamicRegionMenus };
