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
  await page.getByRole("navigation", { name: "采购阶段" }).waitFor();
  assert.equal(new URL(page.url()).origin, base);
  async function api(method, path, data) {
    const response = await page.request.fetch(base + path, { method, ...(data ? { data } : {}) });
    const x = await response.json();
    if (x.code !== 200) throw new Error(path + " " + response.status() + " " + x.message);
    return x.data;
  }
  const menus = await page.locator("a").allTextContents();
  assert.ok(menus.some((x) => x.includes("采购与入库工作台")));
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
  const flow = page.getByRole("navigation", { name: "采购阶段" });
  await page.getByRole("button", { name: "刷新阶段" }).click();
  await flow.getByRole("button", { name: /2. 审批/ }).click();
  await page.getByRole("button", { name: new RegExp(pr.requestNo) }).click();
  await page.getByRole("button", { name: "批准", exact: true }).click();
  await page.getByRole("button", { name: "确认批准", exact: true }).click();
  await page.getByRole("button", { name: "转采购单", exact: true }).click();
  await page.getByLabel("供应商").selectOption(String(supplier.id));
  await page.getByRole("button", { name: "确认转单", exact: true }).click();
  await page.getByRole("button", { name: "查看明细、剩余量与入库批次", exact: true }).click();
  const date = new Date().toISOString().slice(0, 10);
  await page.getByLabel("批次 1 实际生产日期").fill(date);
  await page.getByLabel("批次 1 入库台数").fill("1");
  await page.getByRole("button", { name: "确认入库", exact: true }).click();
  await page.getByText("本次入库 1 台", { exact: true }).waitFor();
  await page.getByText(/待收 1 台/).waitFor();
  const po = (await api("GET", "/api/purchase-orders/page?current=1&size=1&requestId=" + pr.id)).records[0];
  assert.equal(po.requestId, pr.id);
  assert.equal(po.status, 30);
  const receipts = await api("GET", "/api/purchase-orders/" + po.id + "/receipts?current=1&size=10");
  assert.equal(receipts.total, 1);
  assert.equal(receipts.records[0].batches[0].acceptedQuantity, 1);
  console.log("PASS purchase create/approve/convert/partial-receipt, exact request and receipt evidence");

  await api("POST", "/api/todos/scan");
  await page.goto(base + "/admin/inspection-workbench");
  const inspectionFlow = page.getByRole("navigation", { name: "巡检阶段" });
  await inspectionFlow.waitFor();
  const todoRow = page.getByRole("row").filter({ has: page.getByRole("button", { name: "记录巡检", exact: true }) }).first();
  await todoRow.getByRole("button", { name: "记录巡检", exact: true }).click();
  await page.getByRole("radio", { name: "正常", exact: true }).check();
  await page.getByRole("button", { name: "提交巡检", exact: true }).click();
  const detail = page.getByRole("region", { name: "单笔巡检全流程" });
  await detail.getByText("正常，无需整改", { exact: true }).waitFor();
  await inspectionFlow.getByRole("button", { name: /4. 待复核/ }).click();
  await page.getByRole("region", { name: "巡检阶段队列" }).getByRole("heading", { name: "待复核" }).waitFor();
  console.log("PASS due inspection submits from workbench and links to its exact recorded result");

  await page.goto(base + "/admin/facility-operations");
  const phases = page.getByRole("navigation", { name: "设施处置阶段" });
  await phases.waitFor();
  for (const name of ["上报待核实", "影响核实与方案", "处置复验", "恢复与归档"]) {
    const button = phases.getByRole("button", { name: new RegExp(name + ".*[0-9]") });
    await button.click();
    await page.getByRole("region", { name: "设施事件队列" }).getByRole("heading", { name, exact: true }).waitFor();
  }
  console.log("PASS facility stage counts and queue navigation");
 } finally { await browser.close(); }
})().catch((error) => { console.error(error.message); process.exitCode = 1; });
