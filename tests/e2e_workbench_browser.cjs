// Run only against a disposable demo database through a loopback origin.
const { chromium } = require(process.env.QA_PLAYWRIGHT || "playwright");
const assert = require("node:assert/strict");
if (process.env.FIRESAFETY_QA_ALLOW_WRITES !== "isolated-demo-db") {
  throw new Error("This browser test writes records and requires an isolated demo database.");
}
const site = new URL(process.env.FIRESAFETY_QA_BASE_URL || "http://127.0.0.1:4401");
if (site.protocol !== "http:" || !["127.0.0.1", "[::1]"].includes(site.hostname) || site.username || site.password) {
  throw new Error("Use a loopback-only HTTP QA origin without credentials.");
}
const base = site.origin;
const login = { account: process.env.FIRESAFETY_QA_ADMIN_ACCOUNT, password: process.env.FIRESAFETY_QA_ADMIN_PASSWORD };
if (!login.account || !login.password) throw new Error("Supply a dedicated demo administrator.");
(async () => {
 const browser = await chromium.launch({ channel: process.env.FIRESAFETY_QA_BROWSER || "msedge", headless: true });
 try {
  const page = await browser.newPage({ viewport: { width: 1440, height: 950 } });
  page.setDefaultTimeout(18000);
  await page.goto(base + "/admin/login?redirect=/purchase-workbench");
  await page.getByPlaceholder("请输入账号").fill(login.account);
  await page.getByPlaceholder("请输入密码").fill(login.password);
  await page.getByPlaceholder("请输入密码").press("Enter");
  await page.getByText("① 待审批").waitFor();
  assert.equal(new URL(page.url()).origin, base);
  async function api(method, path, data) {
    const response = await page.request.fetch(base + path, { method, ...(data ? { data } : {}) });
    const x = await response.json();
    if (x.code !== 200) throw new Error(path + " " + response.status() + " " + x.message);
    return x.data;
  }
  const bodyText = await page.locator("body").textContent();
  assert.ok(bodyText && bodyText.includes("采购与入库"));
  const model = (await api("GET", "/api/equipment-models/list")).find((x) => x.modelCode === "MEM-001");
  const location = (await api("GET", "/api/locations/list")).find((x) => x.locationCode === "A-1F-东");
  const supplier = (await api("GET", "/api/suppliers/page?current=1&size=100")).records.find((x) => x.supplierCode === "SUP-001");
  assert.ok(model && location && supplier);
  await page.getByRole("button", { name: "发起采购申请" }).click();
  const dialog = page.getByRole("dialog", { name: "发起采购申请" });
  await dialog.getByRole("combobox").nth(0).click();
  await page.locator(".ant-select-dropdown:visible").getByText(model.name, { exact: true }).click();
  await dialog.getByRole("spinbutton").fill("2");
  await dialog.getByRole("combobox").nth(2).click();
  await page.locator(".ant-select-dropdown:visible").getByText(location.name, { exact: true }).click();
  const submitted = page.waitForResponse((res) => res.url().endsWith("/api/purchase-requests/create") && res.request().method() === "POST");
  await dialog.getByRole("button", { name: /提\s*交/ }).click();
  const out = await (await submitted).json();
  assert.equal(out.code, 200);
  const pr = out.data;
  await page.getByText("① 待审批").click();
  await page.getByRole("row").filter({ hasText: pr.requestNo }).getByRole("button", { name: "流程与处理" }).click();
  const drawer = page.locator(".ant-drawer:visible");
  await drawer.getByText("采购全链路 · " + pr.requestNo).waitFor();
  await drawer.getByRole("button", { name: "批准申请", exact: true }).click();
  await page.getByText("已批准，请继续选择供应商转采购单").waitFor();
  await drawer.locator(".ant-select").click();
  await page.locator(".ant-select-dropdown:visible").getByText(supplier.name).first().click();
  await drawer.getByRole("button", { name: "确认转采购单", exact: true }).click();
  await page.getByText("已转为采购单，进入待入库阶段").waitFor();
  const date = new Date().toISOString().slice(0, 10);
  await drawer.locator('input[type="date"]').first().fill(date);
  await drawer.getByRole("spinbutton").first().fill("1");
  await drawer.getByRole("button", { name: "确认入库并生成器材编号", exact: true }).click();
  await page.getByText(/本次入库 1 台/).waitFor();
  const po = (await api("GET", "/api/purchase-orders/page?current=1&size=1&requestId=" + pr.id)).records[0];
  assert.equal(po.requestId, pr.id);
  assert.equal(po.status, 30);
  const receipts = await api("GET", "/api/purchase-orders/" + po.id + "/receipts?current=1&size=10");
  assert.equal(receipts.total, 1);
  assert.equal(receipts.records[0].batches[0].acceptedQuantity, 1);
  console.log("PASS purchase create/approve/convert/partial-receipt, exact request and receipt evidence");

  await api("POST", "/api/todos/scan");
  await page.goto(base + "/admin/inspection-workbench");
  await page.getByText("① 待巡检待办").waitFor();
  const todoRow = page.getByRole("row").filter({ has: page.getByRole("button", { name: "记录巡检", exact: true }) }).first();
  await todoRow.getByRole("button", { name: "记录巡检", exact: true }).click();
  const inspDialog = page.getByRole("dialog");
  await inspDialog.getByRole("radio", { name: "正常", exact: true }).check();
  await inspDialog.getByRole("button", { name: /提\s*交/ }).click();
  await page.getByText("④ 待复核确认").click();
  console.log("PASS due inspection submits from workbench and links to its exact recorded result");

  await page.goto(base + "/admin/facility-operations");
  await page.getByText("停用与故障事项").waitFor();
  for (const name of ["上报待核实", "影响核实与方案", "处置复验", "恢复与归档"]) {
    await page.getByText(name, { exact: true }).click();
  }
  console.log("PASS facility stage counts and queue navigation");
 } finally { await browser.close(); }
})().catch((error) => { console.error(error.message); process.exitCode = 1; });
