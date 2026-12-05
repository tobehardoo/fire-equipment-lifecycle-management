// Runs only on an isolated ERP; creates synthetic users, grants and purchase requests.
const assert = require("node:assert/strict");
const { randomBytes, randomInt } = require("node:crypto");
const fs = require("node:fs/promises");
const path = require("node:path");
const { setTimeout: sleep } = require("node:timers/promises");
const { chromium } = require(process.env.QA_PLAYWRIGHT || "playwright");

if (process.env.FIRESAFETY_QA_ALLOW_WRITES !== "isolated-demo-db") {
  throw new Error("Use a disposable demo database with write opt-in.");
}
const site = new URL(process.env.FIRESAFETY_QA_BASE_URL || "http://127.0.0.1:4411");
if (site.protocol !== "http:" || !["127.0.0.1", "[::1]"].includes(site.hostname) || site.username || site.password) {
  throw new Error("Use a loopback-only HTTP QA origin without credentials.");
}
const adminAccount = process.env.FIRESAFETY_QA_ADMIN_ACCOUNT;
const adminPassword = process.env.FIRESAFETY_QA_ADMIN_PASSWORD;
if (!adminAccount || !adminPassword) throw new Error("Supply a dedicated demo administrator.");

const sys = "/api/system-management";
const purchase = "/api/purchase-requests";

async function waitForIsolatedRestart() {
  const barrier = process.env.FIRESAFETY_QA_RESTART_BARRIER;
  if (!barrier) return false;
  if (!path.isAbsolute(barrier) || !(await fs.stat(barrier)).isDirectory()) {
    throw new Error("Use a fresh absolute temporary directory for the restart barrier.");
  }
  const ready = path.join(barrier, "revocation-confirmed");
  const resumed = path.join(barrier, "java-ready");
  await fs.writeFile(ready, "ready\n", { flag: "wx" });
  const deadline = Date.now() + 120_000;
  while (Date.now() < deadline) {
    try {
      if (await fs.readFile(resumed, "utf8") === "ready\n") return true;
    } catch (error) {
      if (error.code !== "ENOENT") throw error;
    }
    await sleep(500);
  }
  throw new Error("Isolated Java restart did not complete.");
}

async function run() {
  const browser = await chromium.launch({ channel: process.env.FIRESAFETY_QA_BROWSER || "msedge", headless: true });
  try {
    const admin = await browser.newPage(), worker = await browser.newPage();
    const base = site.origin;
    const approvalNav = (page) => page.getByRole("navigation", { name: "采购阶段" });
    async function signIn(page, account, password) {
      page.setDefaultTimeout(15000);
      await page.goto(base + "/admin/login?redirect=/purchase-workbench");
      await page.getByPlaceholder("请输入账号").fill(account);
      await page.getByPlaceholder("请输入密码").fill(password);
      await page.getByPlaceholder("请输入密码").press("Enter");
      await approvalNav(page).waitFor();
      assert.equal(new URL(page.url()).origin, base);
    }
    async function api(page, method, path, data) {
      const response = await page.request.fetch(base + path, { method, ...(data === undefined ? {} : { data }) });
      const json = await response.json();
      assert.ok(response.ok() && json.code === 200, path + " HTTP " + response.status() + ": " + json.message);
      return json.data;
    }
    async function requireDenied(page, request) {
      const response = await page.request.post(base + purchase + "/" + request.id + "/approve");
      const body = await response.json();
      assert.ok(response.status() === 403 || body.code === 403, "Scoped approval must be denied");
    }
    async function focusRequest(page, request) {
      await approvalNav(page).getByRole("button", { name: /2. 审批/ }).click();
      await page.getByRole("region", { name: "阶段队列" })
        .getByRole("button", { name: new RegExp(request.requestNo) }).click();
      const detail = page.getByRole("region", { name: "关联业务" });
      await detail.getByRole("heading", { name: request.requestNo + " · 全流程" }).waitFor();
      return detail;
    }

    await signIn(admin, adminAccount, adminPassword);
    const model = (await api(admin, "GET", "/api/equipment-models/list")).find((candidate) => candidate.modelCode === "MEM-001");
    const locations = await api(admin, "GET", "/api/locations/list");
    const a = locations.find((row) => row.building);
    const b = locations.find((row) => row.building && row.building !== a?.building);
    assert.ok(model && a && b, "Fixture requires two distinct buildings and MEM-001");
    const tag = randomBytes(4).toString("hex");
    const reader = "qa_reader_" + tag, approver = "qa_approver_" + tag;
    for (const [key, permissions] of [[reader, ["request.view"]], [approver, ["request.view", "request.approve"]]]) {
      await api(admin, "POST", sys + "/roles", { key, name: key, enabled: true, permissions });
    }
    const createDepartment = (suffix, building) => api(admin, "POST", sys + "/departments", {
      name: "验收" + tag + suffix, enabled: true, allBuildings: false, buildings: [building],
    });
    const deptA = await createDepartment("A", a.building), deptB = await createDepartment("B", b.building);
    const username = "qa_scope_" + tag, realName = "隔离跨部门验收 " + tag;
    const userId = await api(admin, "POST", sys + "/users", { username, realName });
    const assignments = sys + "/users/" + userId + "/assignments";
    const account = "9049" + randomInt(1000000, 10000000);
    const password = "Qa9!" + randomBytes(12).toString("hex");
    try {
      await api(admin, "PUT", assignments, [
        { departmentId: deptA, roleKey: reader }, { departmentId: deptB, roleKey: approver },
      ]);
      const auth = await admin.request.post(base + "/auth/admin/accounts", { data: {
        account, business_username: username, password,
      } });
      assert.ok(auth.ok(), "Cannot create synthetic authentication account: " + auth.status());
      await api(admin, "PUT", sys + "/users/" + userId, { realName, enabled: true });

      const seed = (location) => api(admin, "POST", purchase + "/create", {
        modelId: model.id, targetLocationId: location.id, quantity: 1, reason: 1, remark: "隔离验收 " + tag,
      });
      const aRequest = await seed(a), bRequest = await seed(b), bPending = await seed(b);
      await signIn(worker, account, password);
      const aDetail = await focusRequest(worker, aRequest);
      assert.equal(await aDetail.getByRole("button", { name: "批准", exact: true }).count(), 0);
      await requireDenied(worker, aRequest);

      const bDetail = await focusRequest(worker, bRequest);
      await bDetail.getByRole("button", { name: "批准", exact: true }).click();
      await bDetail.getByRole("button", { name: "确认批准", exact: true }).click();
      await bDetail.getByText("已批准", { exact: true }).waitFor();

      await api(admin, "PUT", assignments, [
        { departmentId: deptA, roleKey: reader }, { departmentId: deptB, roleKey: reader },
      ]);
      await requireDenied(worker, bPending);
      if (await waitForIsolatedRestart()) {
        const authAfter = await worker.request.get(base + "/auth/me");
        assert.ok(authAfter.ok(), "Original authentication cookie must still be valid");
        const authProfile = await authAfter.json();
        assert.equal(authProfile.username, account, "Original session must still represent the same account");
        assert.equal(authProfile.business_user_id, userId, "Original session must retain the same business identity");
        await requireDenied(worker, bPending);
        console.log("PASS original session remains authenticated and revocation survives Java restart");
      }
      await worker.reload();
      const revoked = await focusRequest(worker, bPending);
      assert.equal(await revoked.getByRole("button", { name: "批准", exact: true }).count(), 0);
      console.log("PASS A read only, B approval, and immediate server-side revocation with UI refresh");
    } finally {
      await api(admin, "PUT", sys + "/users/" + userId, { realName, enabled: false });
    }
  } finally {
    await browser.close();
  }
}

run().catch((error) => { console.error(error.message); process.exitCode = 1; });
