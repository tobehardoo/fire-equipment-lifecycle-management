import { createPinia, setActivePinia } from "pinia";
import { beforeEach, expect, it, vi } from "vitest";
import { createMemoryHistory } from "vue-router";
import type { AccessInfo } from "../api/access";
import { fetchAccess } from "../api/access";
import { useAuthStore } from "../stores/auth";
import { createAdminRouter } from "./index";

vi.mock("../api/access", () => ({ fetchAccess: vi.fn() }));

function routerForPermissions() {
  const router = createAdminRouter(createMemoryHistory());
  // Keep the real route table and guards while isolating authorization from page rendering.
  for (const route of router.getRoutes()) {
    if (route.components) route.components.default = { template: "<div />" };
  }
  return router;
}

beforeEach(() => {
  setActivePinia(createPinia());
  vi.resetAllMocks();
  const auth = useAuthStore();
  auth.user = { userId: "u", username: "legacy-admin", role: "admin", businessUserId: 1 };
  auth.resolved = true;
});

it("refreshes on navigation and directs a revoked account to the access status page", async () => {
  let allowed = true;
  vi.mocked(fetchAccess).mockImplementation(async (): Promise<AccessInfo> => ({
    roles: [], permissions: allowed ? ["equipment.view", "dashboard.view"] : [],
    scopes: allowed ? {
      "equipment.view": { restricted: true, locationIds: [22] },
      "dashboard.view": { restricted: true, locationIds: [22] },
    } : {}, platformAdmin: false,
  }));
  const router = routerForPermissions();
  await router.push("/equipment");
  expect(router.currentRoute.value.path).toBe("/equipment");
  allowed = false;
  await router.push("/dashboard");
  expect(router.currentRoute.value.path).toBe("/access");
  expect(useAuthStore().allow("equipment.view")).toBe(false);
  expect(fetchAccess).toHaveBeenCalledTimes(3);
});

it("uses a permitted landing page when a legacy admin lacks the requested page permission", async () => {
  vi.mocked(fetchAccess).mockResolvedValue({
    roles: [{ key: "approver", name: "审批人" }], permissions: ["request.view", "request.approve"],
    scopes: { "request.view": { restricted: true, locationIds: [22] }, "request.approve": { restricted: true, locationIds: [22] } }, platformAdmin: false,
  });
  const router = routerForPermissions();
  await router.push("/equipment-setup");
  expect(router.currentRoute.value.path).toBe("/purchase-workbench");
});

it("keeps the model asset page behind its dedicated platform permission", async () => {
  vi.mocked(fetchAccess).mockResolvedValue({
    roles: [], permissions: ["equipment.view"],
    scopes: { "equipment.view": { restricted: false, locationIds: [] } }, platformAdmin: false,
  });
  const router = routerForPermissions();
  await router.push("/scene-models");
  expect(router.currentRoute.value.path).toBe("/equipment");
  vi.mocked(fetchAccess).mockResolvedValue({
    roles: [], permissions: ["lobby.model.manage"],
    scopes: { "lobby.model.manage": { restricted: false, locationIds: [] } }, platformAdmin: true,
  });
  await router.push("/scene-models");
  expect(router.currentRoute.value.path).toBe("/scene-models");
});

it("redirects legacy standalone routes to unified workbenches with stage queries", async () => {
  vi.mocked(fetchAccess).mockResolvedValue({
    roles: [], permissions: ["request.view", "remediation.view"],
    scopes: {
      "request.view": { restricted: true, locationIds: [22] },
      "remediation.view": { restricted: true, locationIds: [22] },
    }, platformAdmin: false,
  });
  const router = routerForPermissions();
  await router.push("/approvals");
  expect(router.currentRoute.value.path).toBe("/purchase-workbench");
  expect(router.currentRoute.value.query).toEqual({ stage: "approval" });
  await router.push("/remediations?caseId=15");
  expect(router.currentRoute.value.path).toBe("/inspection-workbench");
  expect(router.currentRoute.value.query).toEqual({ stage: "remediation", caseId: "15" });
});
