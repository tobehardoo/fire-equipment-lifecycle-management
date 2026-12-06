// Disposable PostgreSQL only: publishes a synthetic campus as release 1.
const assert = require("node:assert/strict");
const { createHash } = require("node:crypto");
const { chromium } = require(process.env.QA_PLAYWRIGHT || "playwright");

assert.equal(process.env.FIRESAFETY_QA_ALLOW_WRITES, "isolated-demo-db");
function origin(name) {
  const url = new URL(process.env[name]);
  assert.equal(url.protocol, "http:");
  assert.equal(url.hostname, "127.0.0.1");
  assert.ok(url.port && !url.username && !url.password && url.pathname === "/" && !url.search && !url.hash);
  return url.origin;
}
const admin = origin("FIRESAFETY_QA_BASE_URL");
const display = origin("FIRESAFETY_QA_DISPLAY_URL");
assert.notEqual(admin, display);
const account = process.env.FIRESAFETY_QA_ADMIN_ACCOUNT;
const password = process.env.FIRESAFETY_QA_ADMIN_PASSWORD;
assert.ok(account && password);

function fixture() {
  const vertices = Buffer.alloc(36);
  [-2, 0, 0, 2, 0, 0, 0, 6, 0].forEach((n, index) => vertices.writeFloatLE(n, index * 4));
  const gltf = { asset: { version: "2.0" }, scene: 0, scenes: [{ nodes: [0, 1] }],
    nodes: [{ name: "QA-West", mesh: 0, translation: [-6, 0, 0] },
      { name: "QA-East", mesh: 0, translation: [6, 0, 0] }],
    buffers: [{ byteLength: vertices.length }],
    bufferViews: [{ buffer: 0, byteOffset: 0, byteLength: vertices.length, target: 34962 }],
    accessors: [{ bufferView: 0, componentType: 5126, count: 3, type: "VEC3", min: [-2, 0, 0], max: [2, 6, 0] }],
    materials: [{ doubleSided: true }],
    meshes: [{ primitives: [{ attributes: { POSITION: 0 }, material: 0 }] }] };
  const raw = Buffer.from(JSON.stringify(gltf));
  const json = Buffer.concat([raw, Buffer.alloc((4 - raw.length % 4) % 4, 0x20)]);
  const header = Buffer.alloc(20);
  header.write("glTF", 0); header.writeUInt32LE(2, 4);
  header.writeUInt32LE(28 + json.length + vertices.length, 8);
  header.writeUInt32LE(json.length, 12); header.write("JSON", 16);
  const bin = Buffer.alloc(8);
  bin.writeUInt32LE(vertices.length); bin.writeUInt32LE(0x004e4942, 4);
  return Buffer.concat([header, json, bin, vertices]);
}

async function envelope(response) {
  assert.ok(response.ok(), `HTTP ${response.status()} from ${new URL(response.url()).pathname}`);
  const result = await response.json();
  assert.equal(result.code, 200);
  return result.data;
}

async function run() {
  const browser = await chromium.launch({ channel: process.env.FIRESAFETY_QA_BROWSER || "msedge",
    args: ["--use-angle=swiftshader", "--enable-unsafe-swiftshader"] });
  try {
    const anonymous = await browser.newContext();
    const publicPage = await anonymous.newPage();
    const initial = await envelope(await publicPage.request.get(display + "/api/public-display/scene"));
    assert.equal(initial.source, "sample", "Refusing to write unless the public scene has never been published");
    assert.equal(initial.buildings.length, 2, "Use the fresh two-building demo dataset");
    const [west, east] = initial.buildings.map(({ key }) => key);
    const page = await browser.newPage();
    page.setDefaultTimeout(15000);
    publicPage.setDefaultTimeout(15000);
    await page.goto(admin + "/admin/login?redirect=/scene-models");
    await page.getByPlaceholder("请输入账号").fill(account);
    await page.getByPlaceholder("请输入密码").fill(password);
    await page.getByPlaceholder("请输入密码").press("Enter");
    await page.getByRole("heading", { name: "导入 GLB 模型" }).waitFor();
    const model = fixture();
    await page.getByPlaceholder("例如：园区主模型").fill("QA campus two buildings");
    await page.locator('select').first().selectOption("campus");
    await page.locator('input[type="file"]').setInputFiles({ name: "synthetic-campus.glb", mimeType: "model/gltf-binary", buffer: model });
    await page.getByRole("button", { name: "导入模型" }).click();
    await page.getByText("模型已入库", { exact: false }).waitFor();
    const draft = page.getByRole("region", { name: "大厅场景草稿" });
    await draft.getByRole("button", { name: "选用上方正在预览的模型" }).click();
    const westNode = draft.getByLabel(west + " 模型节点", { exact: true });
    const eastNode = draft.getByLabel(east + " 模型节点", { exact: true });
    const save = draft.getByRole("button", { name: "保存草稿" });
    const publish = draft.getByRole("button", { name: "发布到大厅" });
    await westNode.selectOption({ label: "#0 QA-West" });
    await eastNode.selectOption({ label: "#0 QA-West" });
    await draft.getByText("同一个模型节点不能绑定多栋楼。", { exact: false }).waitFor();
    assert.ok(await save.isDisabled());
    await eastNode.selectOption({ label: "#1 QA-East" });
    await draft.locator("canvas").waitFor({ state: "visible" });
    assert.ok(await publish.isDisabled());
    await save.click();
    await draft.getByText("草稿已保存。", { exact: false }).waitFor();
    assert.equal((await envelope(await publicPage.request.get(display + "/api/public-display/scene"))).source, "sample");
    await page.reload();
    await westNode.waitFor();
    assert.equal(await westNode.locator("option:checked").textContent(), "#0 QA-West");
    assert.equal(await eastNode.locator("option:checked").textContent(), "#1 QA-East");
    page.once("dialog", (dialog) => dialog.accept());
    await publish.click();
    await draft.getByText("已发布版本 #1", { exact: false }).waitFor();
    const published = await envelope(await publicPage.request.get(display + "/api/public-display/scene"));
    assert.equal(published.source, "published");
    assert.equal(published.version, "release-1");
    assert.equal(published.model.sceneType, "campus");
    const bindings = Object.fromEntries(published.model.bindings.map((row) => [row.building, row.nodeIndex]));
    assert.deepEqual(bindings, { [west]: 0, [east]: 1 });
    const binaryUrl = new URL(published.model.modelUrl, display);
    assert.equal(binaryUrl.origin, display);
    assert.equal(binaryUrl.pathname, "/api/public-display/model");
    const response = await publicPage.request.get(binaryUrl.href);
    assert.ok(response.ok());
    assert.equal(response.headers()["content-type"], "model/gltf-binary");
    const hash = (bytes) => createHash("sha256").update(bytes).digest("hex");
    assert.equal(hash(await response.body()), hash(model));
    await publicPage.goto(display + "/display/");
    await publicPage.getByText("已发布模型", { exact: true }).waitFor();
    await publicPage.locator(".published-canvas canvas").waitFor({ state: "visible" });
    await publicPage.getByRole("button", { name: new RegExp(east) }).filter({ has: publicPage.locator("strong") }).first().click();
    await publicPage.getByRole("complementary").getByRole("heading", { name: east, exact: true }).waitFor();
    console.log("PASS: synthetic campus upload, duplicate-node barrier, draft isolation, persisted bindings, publish, anonymous SHA-256, and Edge display selection");
  } finally {
    await browser.close();
  }
}

run().catch((error) => { console.error(error); process.exitCode = 1; });
