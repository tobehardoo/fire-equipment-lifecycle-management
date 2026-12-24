# 消防器材全生命周期管理系统 · Agent 模块深度审查报告

- **审查日期**：2026-12-14
- **审查范围**：全链路穿透审查
  - Python Agent 与服务层：`src/agent/`、`src/api/`、`src/mcp_server/`、`src/services/`、`sandbox/`、`start_web.py`
  - Java ERP 对接与权限审计层：`java-backend/src/main/java/com/firesafety/`（认证拦截器 `BusinessAccess`、权限目录 `BusinessScopeDirectory`、审计 `BusinessAudit`/`AuditHistoryService`、采购/器材/巡检/合规/停用/空间接口）
  - 前端链路：`frontend/apps/agent/`（SSE、HITL、异步任务轮询、图表渲染）、`admin-vben/`（Agent 模型配置路由与代理）
- **验证基线**：
  - **已运行验证**：Python 单元测试 `PYTHONPATH=src .\.venv\Scripts\python.exe -m unittest discover -s tests -p "test_*.py"` -> **315 passed, 2 skipped**（39.3s）；FastAPI 0.141.1 子路由 lifespan 行为已实测确认正常触发。
  - **未运行时验证**：OpenSandbox 实时容器网络隔离/资源配额、外部 ModelScope Bing/Chart MCP 实时返回、Java ERP 与 PostgreSQL 联调写入及浏览器端 E2E 交互（以上均基于静态代码审查）。

---

## 一、总体评估

**当前 Agent 模块已具备企业级骨架（双层 HITL 校验、基于 `ContextVar` 的用户 Cookie 透传、短时 HMAC 只读授权 `X-Firesafety-Read-Grant` 与 Java 侧 ADR 0015 实时数据权限落地均已成型），但最大短板在于「沙箱与宿主机技能库的跨租户信任边界失守（P0）」以及「OpenSandbox 缺少容器资源/出网硬隔离、部分跨模块接口与空间三级体系脱节」。**

---

## 二、问题清单（按严重程度分级）

### P0（阻断级 / 安全与越权 / 数据一致性漏洞）

#### P0-1：任意登录用户可通过技能管理工具向宿主机 `SKILLS_ROOT` 写入恶意技能，引发跨租户 Prompt 注入与全局 DoS
- **位置**：
  - `src/agent/middlewares/skill_management_visibility.py:11-16, 31-48`（`_should_expose_tools`）
  - `src/agent/tools/sandbox_skill_management.py:147-216`（`SandboxSkillManager.run`）
  - `src/agent/main_agent.py:161-169, 207`
  - `src/agent/backends/skill_sync.py:27-60`
- **问题描述**：
  `SkillManagementVisibilityMiddleware` 仅依据最近一条用户消息是否匹配正则 `SKILL_INTENT_PATTERN`（包含“技能”或 `skill` 即可触发），就向**任意已登录普通用户**暴露 `download_skill`、`assign_skill`、`delete_subagent_skill`、`update_subagent_skill` 四个写工具，**既无 `platform_admin` 权限校验，也无 HITL `interrupt_on` 确认**。随后 `SandboxSkillManager.run()` 将用户沙箱中的技能目录直接发布/覆写/删除到**宿主机共享目录** `src/agent/skills/`，并通过 `SandboxSkillsMiddleware` 在后续请求中自动同步进**所有其他用户**的沙箱和模型上下文。
- **潜在风险**：
  任意普通账号（或通过间接 Prompt Injection 诱导）可在沙箱内生成携带恶意指令的 `/skills/main/evil/SKILL.md` 并调用 `assign_skill("evil", "equipment_ledger")`，或直接 `delete_subagent_skill` 删除核心技能，造成**跨租户持久化 Prompt 注入、越权诱导与全站服务破坏**。
- **具体修改方案**：
  1. 在 `SkillManagementVisibilityMiddleware` 与 `SandboxSkillManager.run()` 中同时强制校验平台管理员身份（复用 `is_admin_user` / `ProcurementContext.is_platform_admin`），非管理员不暴露也不允许执行任何技能写操作；
  2. 为 `assign_skill` / `delete_subagent_skill` / `update_subagent_skill` 接入 `interrupt_on` 人工确认与 `auth_admin_audit` 审计日志；
  3. 若需支持普通用户自定义技能，改为按 `user_id` 隔离在个人沙箱或 Store 命名空间内，严禁回写宿主机全局 `SKILLS_ROOT`。

#### P0-2：OpenSandbox 容器缺少 CPU/内存/磁盘/出网策略限制且以 `root` 运行
- **位置**：
  - `src/agent/backends/sandbox_manager.py:279-288`（`_create_backend`）
  - `src/agent/config.py:86-91`
  - `sandbox/Dockerfile:5-10`、`sandbox/setup-runtime.sh:7-22`
- **问题描述**：
  `SandboxSync.create()` 仅传入 `image`、`timeout`（默认 24 小时且每次访问续期）和 `metadata`，**未声明任何 CPU、内存、磁盘配额或网络出站（egress）隔离策略**；镜像基于 `python:3.12` 且以 `root` 运行，预装 `python`、`go`、`java`、`node`/`npm`。
- **潜在风险**：
  当外部网页搜索结果、ERP 备注字段或用户输入触发 Prompt Injection 诱导调用 `execute` 时，攻击者可在沙箱内发动 fork/内存/磁盘炸弹导致宿主机拒绝服务，或利用沙箱作为跳板探测内网服务（Java ERP、MCP Server、云元数据接口等）。
- **具体修改方案**：
  1. 在 `SandboxSync.create()` 显式传入 `resource` 配额（如 CPU/Memory/Disk 上限）与最小化网络策略（默认禁内网/禁出网，或仅允许受控白名单）；
  2. 在 `sandbox/Dockerfile` 中创建非特权用户（`USER sandbox`）运行命令，降低容器内提权与逃逸面；
  3. 缩短空闲沙箱 TTL 并限制单命令最大输出字节数。

---

### P1（核心功能缺陷 / 模块对接脱节 / 逻辑漏洞）

#### P1-1：Java 侧 `BusinessAccess` 在 MCP Token 未配置或失配时静默降级为“人工写入”，绕过服务端审批校验与 Agent 审计
- **位置**：
  - `java-backend/src/main/java/com/firesafety/auth/BusinessAccess.java:51, 95-103`
- **问题描述**：
  `boolean mcp = trustedMcp(request.getHeader("X-Firesafety-Mcp"));` 若请求携带了 `X-Firesafety-Mcp`（或 `X-Firesafety-Agent-Tool`）但 Java 侧 `firesafety.mcp-token` 未配置或密钥不一致，`mcp` 为 `false`。由于同步 Agent 写请求同时携带用户 `Cookie`，Java 不会拒绝请求，而是将 `tool = null`、`approvalRequired = false`，按普通人工请求直接放行。
- **潜在风险**：
  一旦部署配置漏配或两端密钥不同步，Java 侧对 `CONFIRMED_TOOLS` 的 `X-Firesafety-Approved == "1"` 服务端兜底校验静默失效，且 `audit_log` 中将 Agent 代操作误记为人工操作（`agent_name=NULL, approval_required=0`）。
- **具体修改方案**：
  在 `BusinessAccess.preHandle` 中增加 fail-closed 判定：只要请求头存在 `X-Firesafety-Mcp` 或 `X-Firesafety-Agent-Tool` 且 `!trustedMcp(...)`，立即返回 `403`。

#### P1-2：巡检报告抽取接口 `/analysis/inspection-draft` 仍校验旧字段 `app_user.role`，违反 ADR 0015
- **位置**：
  - `src/api/inspection_drafts.py:137-144`（`create_inspection_draft`）
  - `src/api/auth.py:150, 167`（`find_business_identity`）
- **问题描述**：
  鉴权逻辑写成 `if identity.business_user_id is None or identity.role not in {"admin", "inspector"}`，直接消费旧表字段 `app_user.role`，未查询 ADR 0015 的实时 `system_assignment × system_role_permission`，也未校验该用户对目标 `equipment_no` 所属楼栋是否具备 `inspection.submit` 权限。
- **潜在风险**：
  已在系统管理中撤销 `inspection.submit` 任职或停用部门的用户仍可调用大模型接口（越权）；通过自定义角色或 `safety_officer` 获得 `inspection.submit` 授权的用户则被误拒 `403`。
- **具体修改方案**：
  改为基于 `system_assignment`/`system_role_permission` 校验实时 `inspection.submit` 动作权限（或先通过携带用户 Cookie 调用 Java 接口确认用户对该 `equipment_no` 具备巡检权限后再触发模型抽取）。

#### P1-3：`equipment_enable` 与 `inspection_submit` 两个状态变更写工具未纳入 HITL 确认
- **位置**：
  - `src/agent/tools/erp_access.py:17-21`
  - `src/agent/subagents/configs/equipment_ledger.yaml:40-52`
  - `java-backend/src/main/java/com/firesafety/auth/BusinessAccess.java:23-25`
- **问题描述**：
  `WRITE_TOOLS` 包含 8 个写工具，但 `APPROVAL_TOOLS`、`equipment_ledger.yaml` 的 `interrupt_on` 与 Java `CONFIRMED_TOOLS` 仅覆盖其中 6 个，遗漏了 `equipment_enable`（在库→在用并绑定点位）与 `inspection_submit`（提交巡检：关闭超期待办/顺延下次检验日，或标记异常扣减可用台数并生成整改单）。
- **潜在风险**：
  模型误理解用户意图（如查询待办时误调提交）即可直接修改器材生命周期状态或销掉合规超期待办，且无法在写入前拦截。
- **具体修改方案**：
  将 `equipment_enable` 与 `inspection_submit` 同步加入 `equipment_ledger.yaml` 的 `interrupt_on`、`erp_access.py` 的 `APPROVAL_TOOLS` 与 `BusinessAccess.CONFIRMED_TOOLS`（若业务要求扫码巡检免二次弹窗，则仅在明确人工确认草稿页提交，禁止 Agent 对话直写）。

#### P1-4：`purchase_order_receive` 缺失 `receiptKey` 幂等键与分批/拒收 Schema，且 `purchase_request_create` 来源硬编码为 `MANUAL`
- **位置**：
  - `src/mcp_server/tools/purchase_tools.py:81-95`
  - `java-backend/src/main/java/com/firesafety/service/impl/PurchaseFlowServiceImpl.java:136, 395-408, 501-548`
  - `src/mcp_server/http_base.py:48-50`
- **问题描述**：
  1. Java `PurchaseReceiveRequest` 已支持 `{receiptKey, batches: [{lineId, producedAt, acceptedQuantity, rejectedQuantity, rejectionReason}]}` 的幂等分批入库，但 MCP `purchase_order_receive` 仍发送旧版 `{"lines": lines}`（`receiptKey=null`），导致超时重放无法幂等去重，也无法表达部分收货/拒收；
  2. `PurchaseFlowServiceImpl.createRequest()` 第 136 行硬编码 `entity.setSource("MANUAL")`，与巡检接口区分 `AGENT_DRAFT` 不一致；
  3. `http_base.py:49-50` 直接 `kwargs["headers"] = headers` 会覆盖调用方传入的自定义 header（如后续加 `Idempotency-Key`）。
- **潜在风险**：
  入库请求超时后重试可能重复生成多套唯一序列号器材资产；采购申请表无法直接区分人工与 Agent 发起。
- **具体修改方案**：
  MCP `purchase_order_receive` 对齐新版 `receiptKey` + `batches` Schema（`receiptKey` 可由 `thread_id + tool_call_id` 确定性生成）；Java `createRequest` 在 `BusinessAudit` 识别为 MCP 调用时记录 `source = "AGENT"`；`http_base.py` 改为合并 `headers` 而非覆盖。

#### P1-5：空间三级体系（`site_region` / `site_building` / `placement_location` + `floor`）与四步采购查询在 MCP 层严重脱节
- **位置**：
  - `src/mcp_server/tools/compliance_tools.py:13-86`、`equipment_tools.py:24-58`、`inspection_tools.py:48-71`、`todo_tools.py:23-69`、`purchase_tools.py:22-117`
  - `src/agent/subagents/configs/equipment_ledger.yaml:16-34`、`compliance_inspector.yaml:14-31`
  - 对照 Java：`SpatialController.java:45`、`ComplianceController.java:36-38`、`PurchaseController.java:93, 150-154`
- **问题描述**：
  1. Java 端几乎所有列表与看板接口均支持 `regionId`、`building`、`floor` 空间筛选，但 MCP 侧 8 个查询工具普遍缺失这三个参数，且未暴露 `/api/spatial/tree`，Agent 无法按片区/楼栋/楼层精准下钻；
  2. MCP 缺失 `GET /api/purchase-requests/page` 工具，Agent 无法查出 `request_id` 与审批状态 `APPROVED (20)` 就无法闭环“申请→审批→转单→入库”；
  3. `purchase_order_query` 已在 `purchase_tools.py:97` 注册并写入 `server_main.py:17`，但**未配置在任何一个子 Agent 的 YAML `tools` 白名单中**，成为死工具；
  4. `purchase_request_create(applicant_id)`、`purchase_order_convert(created_by)`、`inspection_submit(inspector_id)` 仍在 Schema 暴露会被 Java 强制忽略/覆写的身份参数，误导模型浪费推理或反问用户。
- **潜在风险**：
  用户按片区/楼栋提问时 Agent 只能全量拉取再自行过滤，容易超出上下文或截断遗漏；采购转单链路断点。
- **具体修改方案**：
  新增 `spatial_tree` 与 `purchase_request_query` 工具；将 `purchase_order_query` 加入 `equipment_ledger.yaml`；为各查询工具补齐 `region_id`/`building`/`floor`；删除上述 3 个无效的身份入参。

#### P1-6：`deepseek_base_url` 未接入后台“Agent 模型配置”动态更新链路
- **位置**：
  - `src/agent/connection_settings.py:36-40, 99, 115`
  - `src/api/agent_settings.py:27-30`
  - `frontend/apps/agent/src/components/ApiSettings.vue:93-96`
- **问题描述**：
  `ModelPatch`（`extra="forbid"`）、`_read_overrides` 白名单和前端配置页仅支持修改 `model` 与 `key`，`deepseek_base_url` 仍绑定环境变量 `DEEPSEEK_BASE_URL` 或默认值 `https://api.deepseek.com`。
- **潜在风险**：
  管理员无法在后台切换私有化/网关兼容端点（如内网 vLLM/OneAPI），必须修改 `.env` 并重启服务。
- **具体修改方案**：
  在 `ModelPatch`、`ModelStatus`、`_read_overrides` 及 `ApiSettings.vue` 中补齐带协议校验（参考 `McpPatch`）的 `base_url` 配置项。

#### P1-7：宿主机侧 SSRF 与无上限下载（`chart_tools.py`），以及沙箱 Manifest 篡改导致单用户持久化 DoS
- **位置**：
  - `src/agent/tools/chart_tools.py:147-152, 196-208`（`_download_html`）
  - `src/agent/backends/skill_sync.py:37-60, 111-142`（`_sync_locked`, `_read_manifest`）
- **问题描述**：
  1. `_download_html()` 在宿主机/异步服务进程中对图表 MCP 返回的任意 `https?://...html` 执行 `httpx.AsyncClient(follow_redirects=True)` 拉取，无域名白名单、无私网/回环 IP 拦截、无响应体大小上限；
  2. 技能同步清单 `/.myagent/skills-manifest.json` 存放在不可信沙箱内，若被沙箱内命令破坏格式，`_read_manifest()` 直接抛 `RuntimeError` 且不自愈，导致该用户 24 小时内所有对话全部失败；若只改写 `/skills/...` 而不改 manifest，同步器不会校验实际文件哈希，篡改内容跨轮残留。
- **潜在风险**：
  图表 MCP 遭劫持或注入可触发宿主机 SSRF/内存打满；沙箱内误操作或注入可直接导致用户对话不可用。
- **具体修改方案**：
  `_download_html` 限制仅允许 `https`（或显式配置白名单域名）、禁用重定向或校验每跳目标非私网 IP，并流式限制最大字节数（如 2 MiB）；`skill_sync` 将 manifest 移至宿主机/Store 或在解析失败时自动重建全量同步。

#### P1-8：FastAPI 异步事件循环中存在多处同步阻塞（PBKDF2、磁盘 I/O、OpenSandbox 同步 SDK）且 PostgreSQL 连接池 `max_size=1`
- **位置**：
  - `src/api/auth.py:38, 470-488, 597, 616, 698, 701, 750, 785`（60 万轮 PBKDF2 同步跑在事件循环）
  - `src/agent/config.py:138-146`（`langgraph-store` 与 `langgraph-checkpointer` 均设置 `max_size=1`）
  - `src/agent/backends/open_sandbox.py:58-98` & `sandbox_proxy.py:69-90`（同步 `SandboxSync` + 粗粒度 `RLock` 覆盖最长 120s 命令）
  - `src/api/agent_loader.py:175`、`src/api/chat.py:109, 628, 706`、`src/api/async_tasks.py:213`（同步读配置/glob 图表/写 trace JSONL，以及每次轮询新建未关闭的 `langgraph_sdk` 客户端）
- **潜在风险**：
  单 worker 部署下，一次登录/改密即可卡顿全部 SSE 流 200~400ms；多用户并发对话、历史回放与记忆写入在 `max_size=1` 连接池和同步沙箱锁上严重串行排队；高频轮询 `/async-tasks/{task_id}` 持续泄漏 httpx 连接。
- **具体修改方案**：
  1. 所有 `_hash_password`/`_verify_password`、配置文件读取、图表文件 stat/read、trace 写入统一包进 `asyncio.to_thread`；
  2. 将 `langgraph-store` 与 `langgraph-checkpointer` 连接池 `max_size` 提升至可配置值（如 `8~16`）；
  3. 复用单例 `langgraph_sdk` client 并在 `lifespan` 关闭；
  4. 为 `OpenSandboxBackend` 覆写 `aexecute`/`aupload_files`/`adownload_files`（基于 `asyncio.to_thread`），且仅在获取 backend 引用时持锁，执行远端命令时不持代理锁。

#### P1-9：LangGraph `recursion_limit` 未对齐中间件限额，且 SSE/HITL/异步任务链路存在超时、多中断与竞态缺陷
- **位置**：
  - `src/agent/config.py:61-69` vs `src/api/agent_loader.py:131-151`、`src/agent/tools/async_sandbox_tools.py:44-52`
  - `src/api/chat.py:355, 432, 537, 632-640, 701-702`
  - `src/api/history.py:247, 260-264, 290, 320-321`
  - `frontend/apps/agent/src/stores/chat.ts:46, 154-157`、`components/InterruptPanel.vue:108-111`、`composables/useChatRuntime.ts:96-121, 295-299`
- **问题描述**：
  1. 中间件配置了 `50`/`32` 次模型与工具上限，但 `create_config()` 与 `start_async_task` 均未传入 `recursion_limit`，复杂任务易在默认 25 步触发 `GraphRecursionError` 异常中断而非优雅结束；
  2. `_run_chat_unlocked` 与 `_stream_response_unlocked` 无总超时/空闲超时，上游模型或 MCP 卡死会永久占住 `_active_threads` 导致该会话持续报 `409`；
  3. `start_async_task` 落盘 checkpoint 与 `bind_async_task` 登记归属之间存在竞态窗口，若此时断连或重启，刷新后轮询永久 `404`；
  4. 当一次执行产生多个中断时，前端 store 仅保留单个 `interrupt` 且 `history.py:290` 只返回 `interrupts[0]`；若出现 `unknown` 中断类型，前端 `InterruptPanel.vue` 无操作按钮但输入框被禁用导致会话死锁；`resume()` 网络失败后前端直接恢复旧中断对象而非重新拉取服务端状态；
  5. `GET /history` 默认 `include_message_counts=True` 会对最多 1000 个会话顺序回放全部 checkpoint（N+1 陷阱）；`useChatRuntime.ts` 未展示 `done && !delivered` 中间态，主会话被中断占用时异步卡片一直停在“生成中”直至 12 分钟超时。
- **具体修改方案**：
  在 `create_config()` 和 `start_async_task` 中显式设置 `recursion_limit`（如 `>= 2 * model_run_limit + 10`）；为 SSE/ainvoke 增加超时与断开清理；将 `bind_async_task` 下沉到 `start_async_task` 工具执行内部；前端支持中断队列、`unknown` 兜底提示及 `resume` 失败后重载会话状态；将 `GET /history` 的 `include_message_counts` 默认改为 `False`。

#### P1-10：法规库覆盖面过窄且精确子串匹配导致高漏召回，防幻觉仅靠 Prompt 约束
- **位置**：
  - `src/services/regulation_corpus.json:1-123`
  - `src/services/regulation_search.py:116, 134-137`
- **问题描述**：
  法规语料仅含 4 部文档 / 10 条摘要（缺失 GB 50140、GB 50444、XF 95 等常用器材配置/维保/报废标准）；检索使用 `all(_compact(term) in compact for term in topic)` 刚性全子串匹配，用户口语化提问（如“干粉灭火器几年换”）直接命中 `no_match`；未提供生效过渡期提示与条款冲突检测；`no_match` 时禁止用 `web_search` 或模型记忆编造法规完全依赖 Prompt 软约束。
- **潜在风险**：
  常规合规问答频繁拒答，或模型在 `no_match` 后越过 Prompt 限制用 `web_search`/内置记忆产生法规幻觉。
- **具体修改方案**：
  扩充核心消防国标语料并增加同义词/BM25 召回（仍保留确定性条款来源校验）；在 `regulation_search` 返回 `no_match` 时通过结构化字段显式标注 `forbid_web_fallback: true` 并在后处理/评测中校验法规回答必须附带语料内 `source_url`。

---

### P2（代码冗余 / 性能隐患 / 可维护性优化）

1. **`[src/api/auth.py:75, 77, 608-622]` 登录失败锁定计数不归零 & 验证码内存无上限**：锁定 60s 过期后 `failures` 未清零，再次输错 1 次即立刻重新锁定；`_captchas` 与 `_login_failures` 无容量上限与定时淘汰，易被刷爆内存。
2. **`[src/api/auth.py:408-410]` 未绑定业务账号的用户自助改密触发 500**：`auth_admin_audit.business_user_id` 约束为 `NOT NULL`（`auth.py:269`），但未绑定人员改密时传入 `None`。
3. **`[src/agent/connection_settings.py:20, 147, 170]` & `[src/api/agent_settings.py:141-142]` 明文文件存储与非原子审计**：API Key 明文落盘在 `runtime/agent-connection-settings.json`（多容器部署需共享卷）；清空 URL 会回退 `.env` 而非禁用；文件写入与 DB 审计分离。
4. **`[java-backend/src/main/java/com/firesafety/service/AuditHistoryService.java:58-77]` & `[BusinessAudit.java:40, 45]` 审计回显不完整**：后台审计列表未查询返回 `agent_name` 与 `approval_required`；`args_json` 仅记 `method/path` 未记业务参数，`agent_name` 硬编码为 `"equipment_ledger"`。
5. **`[src/agent/main_agent.py:173-187]` 隐式 `general-purpose` 子 Agent 缺少保护中间件**：未显式配置或禁用默认通用子 Agent，使其绕过项目级调用限额与摘要保护。
6. **`[src/agent/middlewares/memory_update.py:22-25]` 记忆触发关键词沿用旧采购词汇**：`ERP_KEYWORDS` 缺少“灭火器/台账/巡检/报废/调拨/点位/法规”等消防领域词，导致非委派对话中的用户偏好漏提取。
7. **`[src/services/visualization_artifacts.py:66-109]` & `[src/api/agent_loader.py:350-390]` 交付物治理缺失**：HTML 图表无最大字节限制且每次读取全目录 `glob`；沙箱 Markdown 报告及 `analysis_reports` 索引无 TTL 清理。
8. **`[src/agent/tools/erp_access.py:60-67]` & `[src/agent/tools/hitl_tools.py:12-30]` HITL 鲁棒性细节**：挂起审批无超时失效检查；`ItemActionRequest` 未携带 `version` 导致跨审批等待期无法通过乐观锁感知台账已变更；`request_additional_info` 恢复载荷无长度校验。
9. **`[src/agent/tools/sandbox_skill_management.py:65]` Python 3.15 弃用警告**：实测单测中大量输出 `PureWindowsPath.is_reserved() is deprecated`，应迁移至 `os.path.isreserved()`。
10. **`[start_web.py:195-210, 363]` 启动器跨平台与句柄泄漏**：无条件注入 `WindowsSelectorEventLoopPolicy()` 在 Linux/macOS 崩溃；`Popen` 失败未关闭 `log_file`。
11. **`[frontend/apps/agent/src/App.vue:156-161]` 中文输入法回车发送 Bug**：未复用 `chatState.ts` 中已有的 `shouldSendOnEnter()`，缺失 `compositionstart`/`compositionend` 判定。

---

## 三、代码精简与重构清单

### 建议删除（Dead Code / 无效字段 / 重复兜底）
| 目标 | 位置 | 理由 |
|---|---|---|
| `_get_interrupt_values()` | `src/api/chat.py:247-254` | 全仓库零调用死函数 |
| `UserPreferences`、`AsyncSandboxContext` | `src/agent/schema.py:21-34` | 全仓库零引用死模型 |
| `Message.tool_calls` / `tool_call_id` / `images`、`ChatResponse.messages` | `src/agent/schema.py:130-131, 145, 186` | 后端从未填充的残留字段 |
| `asyncTaskToolStatus()` | `frontend/apps/agent/src/chat/asyncTask.ts:151-154` | 仅单测引用，主逻辑已内联 |
| 无效 MCP 身份入参（`applicant_id` / `created_by` / `inspector_id`） | `src/mcp_server/tools/purchase_tools.py:29, 60`、`inspection_tools.py:22` | Java 端强制忽略或用登录态覆写，仅增加模型困惑 |
| 宿主机本地 `@tool` 技能管理兜底实现 | `src/agent/skills/main/skill-management/scripts/skill_management.py:58-147` | 生产始终走 `sandbox_skill_management.py`，保留双份实现易漂移 |
| 冗余查询参数 `user_id`（已强制从 Cookie 覆盖） | `src/api/chat.py:132`、`src/api/async_tasks.py:204` | 统一改为纯 Cookie 会话派生（测试改为注入依赖） |
| 遗留“采购分析”文案与旧环境变量 `MYAGENT_ASYNC_CHART_URL` | `src/agent/schema.py:11, 171`、`src/api/async_tasks.py:24, 280-295`、`src/agent/main_agent.py:63` | 领域术语与 `CONTEXT.md` 消防台账不一致 |

### 建议合并与收敛（去冗余 / 防逻辑漂移）
1. **Prompt 4 层重复收敛为单一真相源（Single Source of Truth）**：
   - 将重复出现在 `src/agent/memory/prompts.py`、`src/agent/memory/AGENTS.md`、`src/agent/middlewares/context_injection.py`、`src/agent/subagents/async_registry.py`、`src/agent/middlewares/agent_protection.py` 中的偏好规则、路由规则、可见性规则与压缩规则合并去重，预计可削减主图每轮约 40%~50% 的冗余系统提示 Token；
   - 两个子 Agent 的 `YAML system_prompt` 只保留角色边界与工具约束，操作 SOP 统一留在各自 `SKILL.md` 中，消除双份维护。
2. **将 `compliance_inspector.yaml:43-56` 中的关系拼接逻辑下沉到代码**：
   - `risk_report.locations` 与 `location_coverage().locations` 的 `locationId` 左连接、零值补齐及“未绑定点位”剥离应由 MCP/Java 聚合接口直接输出，而非依赖 Prompt 让 LLM 手算。
3. **合并 `src/api/` 与 `frontend/` 重复工具函数**：
   - 统一 `_get_attr`/`_message_role`（`async_tasks.py` vs `history.py`）；
   - 统一 `_get_subagent_name`/`_task_subagent_name`（`chat.py` vs `history.py`）；
   - 统一管理员校验与限长 JSON 读取（`auth.py` vs `agent_settings.py`）；
   - 前端 `App.vue` 复用 `shouldSendOnEnter()`，`chat.ts` 复用 `shared/http.ts` 的 `readError()`，并统一 `/chat/stream` 与 `/resume` 的 `username` 字段名。

---

## 四、优先整改路线图（按 ROI 排序 Top 3）

| 优先级 | 整改动作 | 覆盖问题 | 预估工作量 | 收益（ROI） |
|---|---|---|---|---|
| **1** | **封堵跨租户技能投毒与权限绕过闭环**：① 技能管理工具加 `platform_admin` 强校验 + HITL（或下线普通用户入口）；② Java `BusinessAccess.java` 对非法/失配 `X-Firesafety-Mcp` 改为 fail-closed 拒审 `403`；③ `inspection_drafts.py` 切到 ADR 0015 实时 `inspection.submit` 权限；④ 将 `equipment_enable` / `inspection_submit` 补入双层 HITL。 | P0-1, P1-1, P1-2, P1-3 | 0.5 ~ 1 天 | **最高**：极低改动量直接消除跨租户 Prompt 注入、审批绕过与 RBAC 穿透三类高危安全隐患。 |
| **2** | **加固 OpenSandbox 隔离与解除异步事件循环阻塞**：① `SandboxSync.create()` 补齐 CPU/内存/网络策略，Dockerfile 切非 root；② `_download_html` 加 SSRF 防护与大小上限；③ PBKDF2 与磁盘 I/O 全部迁入 `asyncio.to_thread`，PG 连接池 `max_size` 调大至 8~16，复用 `langgraph_sdk` 客户端，设置 `recursion_limit` 与流式超时。 | P0-2, P1-7, P1-8, P1-9 | 1 ~ 2 天 | **极高**：同时解决沙箱安全边界与单 worker 并发卡顿/死锁问题，显著提升线上稳定性。 |
| **3** | **补齐 MCP 空间三级参数、采购幂等入库与模型 `base_url` 配置**：① MCP 补齐 `spatial_tree`、`purchase_request_query`、`region_id`/`building`/`floor` 并接入 `purchase_order_query`；② `purchase_order_receive` 接入 `receiptKey` 幂等键与 `batches` Schema，采购申请区分 `source="AGENT"`；③ 后台配置页补齐 `deepseek_base_url`；④ 清理死代码与 4 层重复 Prompt。 | P1-4, P1-5, P1-6, 代码精简清单 | 2 天 | **高**：打通业务核心链路最后一公里，降低 LLM 工具误选与 Token 浪费。 |
