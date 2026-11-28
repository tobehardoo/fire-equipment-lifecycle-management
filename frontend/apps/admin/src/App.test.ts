import { flushPromises, mount } from "@vue/test-utils";
import { describe, expect, it } from "vitest";
import { h } from "vue";
import { createMemoryHistory, createRouter } from "vue-router";
import App from "./App.vue";

describe("后台首屏", () => {
  it("在等待首个路由时提示登录校验，完成后显示页面", async () => {
    let releaseAuth!: () => void;
    const authCheck = new Promise<void>((resolve) => {
      releaseAuth = resolve;
    });
    const history = createMemoryHistory();
    history.replace("/");
    const router = createRouter({
      history,
      routes: [{ path: "/", component: { render: () => h("h1", "器材台账") } }],
    });
    router.beforeEach(() => authCheck);
    const wrapper = mount(App, { global: { plugins: [router] } });
    try {
      await flushPromises();
      expect(wrapper.find('[role="status"]').text()).toBe("正在校验登录状态…");

      releaseAuth();
      await router.isReady();
      await flushPromises();
      expect(wrapper.get("h1").text()).toBe("器材台账");
      expect(wrapper.find('[role="status"]').exists()).toBe(false);
    } finally {
      releaseAuth();
      wrapper.unmount();
    }
  });
});
