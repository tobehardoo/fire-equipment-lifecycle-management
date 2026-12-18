// Exercises the production build in Edge using synthetic, independently refreshed snapshots.
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const { chromium } = require(process.env.QA_PLAYWRIGHT || "playwright");

const dist = path.resolve(__dirname, "../frontend/apps/display/dist");
const origin = "http://display-qa.test";
const scene = {
  source: "sample", version: "sample-qa",
  buildings: ["甲楼", "乙楼"].map((key, index) => ({
    key, label: key, x: index * 12, z: 0, width: 5, depth: 5, height: 8,
  })),
  model: null,
};
const first = { key: "甲楼", facilitySystems: 2, categories: [], inspection: { completed: 0, pending: 1 } };
const second = { key: "乙楼", facilitySystems: 1, categories: [{ code: "alarm", label: "火灾自动报警", count: 1 }], inspection: { completed: 1, pending: 0 } };
const metrics = { updatedAt: "2026-12-05T12:00:00+08:00", campus: {
  buildingCount: 2, facilitySystems: 3, unresolvedAreas: 0, inspection: { completed: 1, pending: 1 },
} };
const types = { ".html": "text/html; charset=utf-8", ".js": "text/javascript", ".css": "text/css" };

async function run() {
  const browser = await chromium.launch({ channel: process.env.FIRESAFETY_QA_BROWSER || "msedge" });
  try {
    const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } });
    const pageErrors = [];
    page.on("pageerror", (err) => pageErrors.push(err.message));
    page.setDefaultTimeout(8000);
    await page.clock.install();
    let mode = "late";
    await page.route("**/*", async (route) => {
      const url = new URL(route.request().url());
      if (url.origin !== origin) return route.abort();
      if (url.pathname === "/api/public-display/scene") {
        return route.fulfill({ json: { code: 200, data: scene } });
      }
      if (url.pathname === "/api/public-display/metrics") {
        if (mode === "error") return route.fulfill({ status: 503 });
        return route.fulfill({ json: { code: 200, data: {
          ...metrics, buildings: mode === "late" ? [first] : [first, second],
        } } });
      }
      let file;
      if (url.pathname === "/display/") file = path.join(dist, "index.html");
      else if (/^\/display\/assets\/[a-zA-Z0-9_.-]+$/.test(url.pathname)) {
        file = path.join(dist, "assets", path.basename(url.pathname));
      } else return route.fulfill({ status: 404 });
      return route.fulfill({ contentType: types[path.extname(file)], body: fs.readFileSync(file) });
    });
    await page.goto(origin + "/display/");
    // At 1920x1080 wide screen, both left & right panels open by default for immediate situational density
    const detail = page.getByRole("complementary", { name: "楼栋与巡检信息" });
    await detail.waitFor();
    await page.getByRole("heading", { name: "风险着色态势" }).waitFor();

    // Press Escape to collapse drawers -> verify unattended tour banner appears on auto-tour
    await page.keyboard.press("Escape");
    assert.equal(await page.locator(".floating-drawer").count(), 0);
    await page.clock.fastForward(10_000);
    await page.locator(".tour-banner").getByText("甲楼").waitFor();

    // Open left building index drawer
    await page.getByRole("button", { name: "楼栋索引" }).click();
    const firstCard = page.locator(".building-button", { hasText: "甲楼" });
    const secondCard = page.locator(".building-button", { hasText: "乙楼" });
    await firstCard.waitFor();
    await detail.getByRole("heading", { name: "甲楼" }).waitFor();
    await page.clock.fastForward(10_000);
    await detail.getByRole("heading", { name: "乙楼" }).waitFor();
    assert.match(await secondCard.innerText(), /数据待同步/);
    await detail.getByText("楼栋数据待同步，请稍候刷新。").waitFor();
    assert.doesNotMatch(await detail.innerText(), /今日巡检进度|0\s*套|3\s*套/);
    await secondCard.click(); // Manual selection pauses the tour.
    mode = "ready";
    await page.clock.fastForward(10_000);
    await detail.getByText("火灾自动报警").waitFor();
    assert.match(await detail.innerText(), /100%/);
    assert.match(await secondCard.innerText(), /1\s*套设施/);

    // Exercise building search inside drawer
    const searchInput = page.getByLabel("搜索楼栋名称");
    await searchInput.fill("乙楼");
    assert.equal(await page.locator(".building-button").count(), 1);
    await searchInput.fill("");
    assert.equal(await page.locator(".building-button").count(), 2);

    // Exercise right-rail overlay & filter buttons
    await page.getByRole("button", { name: "风险着色" }).click();
    await page.getByRole("heading", { name: "风险着色态势" }).waitFor();
    await page.getByRole("button", { name: "巡检进度" }).click();
    await page.getByRole("heading", { name: "今日巡检进度" }).waitFor();
    await page.getByRole("button", { name: "设施筛选" }).click();
    await page.getByRole("heading", { name: "设施类别筛选" }).waitFor();

    // Exercise Escape key closing drawers
    await page.keyboard.press("Escape");
    assert.equal(await page.locator(".floating-drawer").count(), 0);
    await page.getByRole("button", { name: "楼栋索引" }).click();

    mode = "error";
    await page.clock.fastForward(15_000);
    await page.getByRole("alert").getByText(/上次成功获取的结果/).waitFor();
    await detail.getByText("火灾自动报警").waitFor();
    await page.getByRole("button", { name: /返回全景/ }).click();
    await detail.getByRole("heading", { name: "园区概览" }).waitFor();
    assert.match(await detail.innerText(), /3\s*套/);
    assert.equal(pageErrors.length, 0, `Unexpected page errors: ${pageErrors.join("; ")}`);
    console.log("PASS: 1920x1080 tour banner, search, right-rail overlays, Escape unwind, stale warning, and zero page errors.");
  } finally {
    await browser.close();
  }
}
run().catch((error) => { console.error(error); process.exitCode = 1; });
