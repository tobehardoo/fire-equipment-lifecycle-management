import { grantTestPermissions } from "../test/access";
import { flushPromises, mount } from "@vue/test-utils";
import { createPinia, setActivePinia } from "pinia";
import { defineComponent, h } from "vue";
import { afterEach, expect, it, vi } from "vitest";
import { createMemoryHistory, createRouter } from "vue-router";
import { useAuthStore } from "../stores/auth";
import PurchaseRequestView from "./PurchaseRequestView.vue";

afterEach(() => vi.unstubAllGlobals());

const dialog = defineComponent({
  props: { modelValue: Boolean, open: Boolean },
  setup: (props, { slots }) => () => (props.open || props.modelValue)
    ? h("section", { class: "draft-form" }, slots.default?.())
    : null,
});
const field = defineComponent({
  props: { label: String },
  setup: (props, { slots }) => () => h("label", [props.label, slots.default?.()]),
});
const option = defineComponent({
  props: { label: String },
  setup: (props) => () => h("option", props.label),
});
const numberInput = defineComponent({
  props: { value: Number, modelValue: Number },
  setup: (props) => () => h("input", { type: "number", value: props.value ?? props.modelValue }),
});
const pass = defineComponent({ setup: (_, { slots }) => () => h("div", slots.default?.()) });
const skip = defineComponent({ setup: () => () => null });
const components = {
  "a-modal": dialog, "el-dialog": dialog,
  "a-form-item": field, "el-form-item": field,
  "a-input-number": numberInput, "el-input-number": numberInput,
  "a-select-option": option, "el-option": option,
  "a-select": pass, "el-select": pass,
  "a-form": pass, "el-form": pass,
  "a-table": skip, "el-table": skip, "el-table-column": skip,
  "a-button": pass, "el-button": pass,
  "a-textarea": skip, "el-input": skip,
  "a-pagination": skip, "el-pagination": skip,
};

it("从点位缺口打开采购草稿时重新读取缺口，且只待人工提交", async () => {
  const respond = (data: unknown) => Promise.resolve(Response.json({ code: 200, data }));
  const fetcher = vi.fn((url: string) => {
    if (url.startsWith("/api/purchase-requests/page?")) {
      return respond({ current: 1, size: 10, total: 0, records: [] });
    }
    if (url === "/api/equipment-models/list") {
      return respond([{ id: 1, name: "手提灭火器", category: "灭火器" }, { id: 8, name: "消火栓", category: "HYDRANT" }]);
    }
    if (url === "/api/locations/list") return respond([{ id: 5, name: "A楼首层" }]);
    if (url === "/api/compliance/coverage?locationId=5") {
      return respond({
        categories: [{ code: "FIRE_EXTINGUISHER", label: "灭火器" }],
        locations: [{
          locationId: 5, locationName: "A楼首层",
          requirements: [{ category: "FIRE_EXTINGUISHER", gapCount: 2 }],
        }],
      });
    }
    throw new Error(`意外请求 ${url}`);
  });
  vi.stubGlobal("fetch", fetcher);
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: "/purchase-requests", name: "purchase-requests", component: PurchaseRequestView }],
  });
  await router.push({
    name: "purchase-requests",
    query: { coverageLocationId: "5", coverageCategory: "FIRE_EXTINGUISHER", coverageQuantity: "3" },
  });
  const pinia = createPinia();
  setActivePinia(pinia);
  useAuthStore().user = { userId: "u-test", username: "safety01", role: "safety_officer", businessUserId: 4 };
  grantTestPermissions(["request.create"]);
  const wrapper = mount(PurchaseRequestView, {
    attachTo: document.body,
    global: { plugins: [pinia, router], components, directives: { loading: {} }, stubs: { TablePager: true } },
  });
  try {
    await flushPromises();
    const draft = wrapper.get(".draft-form");
    expect(draft.text()).toContain("A楼首层");
    expect(draft.text()).toContain("手提灭火器");
    expect(draft.text()).not.toContain("消火栓");
    expect(draft.get('input[type="number"]').element).toHaveProperty("value", "2");
    expect(fetcher.mock.calls.some(([url]) => url === "/api/purchase-requests/create")).toBe(false);
  } finally {
    wrapper.unmount();
  }
});
