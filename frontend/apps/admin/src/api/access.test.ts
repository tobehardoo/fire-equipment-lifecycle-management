import { afterEach, expect, it, vi } from "vitest";
import { fetchAccess } from "./access";

afterEach(() => vi.unstubAllGlobals());

it("rejects an incomplete permission scope instead of enabling controls", async () => {
  vi.stubGlobal("fetch", vi.fn().mockResolvedValue(Response.json({ code: 200, data: {
    roles: [{ key: "custom", name: "自定义角色" }], permissions: ["request.approve"], scopes: {}, platformAdmin: false,
  } })));
  await expect(fetchAccess()).rejects.toThrow("访问权限响应无效");
});

it("reads an authenticated server scope with same-origin credentials", async () => {
  const data = {
    roles: [{ key: "reviewer", name: "审批人" }], permissions: ["request.approve"],
    scopes: { "request.approve": { restricted: true, locationIds: [22] } }, platformAdmin: false,
  };
  const fetcher = vi.fn().mockResolvedValue(Response.json({ code: 200, data }));
  vi.stubGlobal("fetch", fetcher);
  expect(await fetchAccess()).toEqual(data);
  expect(fetcher).toHaveBeenCalledWith("/api/access/me", { credentials: "same-origin" });
});
