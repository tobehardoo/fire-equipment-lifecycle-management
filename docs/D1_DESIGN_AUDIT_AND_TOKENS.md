# 阶段 D1：三端基线审计、HIG 参考映射与统一语义 Token 规范

> 依据：[FRONTEND_DESIGN_STANDARD.md](FRONTEND_DESIGN_STANDARD.md) 与局部 Skill `.agents/skills/apple-design/SKILL.md`  
> 审计日期：2026-12-08

## 一、三端页面清单与基线问题审计

| 应用 | 关键页面 / 入口 | 基线问题（重设计前） | 修复优先级 |
| --- | --- | --- | --- |
| `@fe/display` | 大厅大屏（`/display/`：园区 3D、楼栋详情、楼层 3D/2.5D 下钻、指标轮播） | 1. 未引入 `@shared/styles/design-tokens.css`，整套深色色值硬编码在 `style.css`；<br>2. 首行依赖外网 Google Fonts `@import`，离线/内网环境阻塞；<br>3. 缺少全局 `:focus-visible` 焦点环与 `@media (prefers-reduced-motion: reduce)` 降动效；<br>4. 副标题 `#7f9eaa` 与 `10px` 极小字在远距离大屏上对比度与可读性偏低。 | **P0** |
| `@fe/agent` | Agent 对话（`/`：会话侧栏、流式消息、工具进度、中断审批、图表/报告产物、设置弹窗） | 1. 会话时间 `#6b7c99`（在 `#16213a` 上对比度 3.9:1 < 4.5:1）与 `10px` 字号不满足 WCAG 2.2 AA；<br>2. 删除按钮 `#9c2627`、`#ffc7c3` 硬编码未走语义 Token；<br>3. `textarea:focus { outline: none }` 隐藏原生焦点环且缺少高可见焦点阴影；<br>4. 卡片层级、交互过渡缺少统一动效与降动效约束。 | **P0** |
| `@fe/admin` | 后台管理（`/admin/`：看板、器材台账、采购/巡检/设施三大工作台、场景模型与楼层编辑器、系统管理、登录）与移动巡检（`/admin/mobile-inspection`，390px 窄屏） | 1. 共享 Token `--color-ink-4: #94a3b8` 与 `antd-theme.ts` `colorTextTertiary: "#94a3b8"` 在白底对比度仅 **2.56:1**（低于 WCAG 2.2 AA 4.5:1）；<br>2. `admin.css` 中 `.brand small` 硬编码 `#6b7c99` 且 `10px`；<br>3. 缺少全局 `:focus-visible` 焦点环与降动效规则；<br>4. 390px 移动巡检页需确保主交互按钮触控热区满足 `>= 44px`。 | **P0** |

## 二、Apple HIG 参考章节记录与 Web 适配取舍

| HIG 文件与章节 | 采纳原则（映射到中文 Vue Web） | 未采纳项及原因 |
| --- | --- | --- |
| `accessibility.md › Vision` & `Mobility` | 文本对比度 `>= 4.5:1`（大字/加粗 `>= 3:1`）；不单靠颜色传递风险五态；移动端触控目标 `>= 44px` (`--touch-min: 44px`) | 不强求 iOS Dynamic Type 原生 API，改用 CSS `rem`/变量与响应回流满足 WCAG 2.2 缩放 |
| `color.md › Best practices / Inclusive color / System colors` | 统一语义 Token 单一来源，严禁组件散落硬编码色值；风险五态保留文字与图形提示 | 不引入 Apple 平台专属动态色 API |
| `typography.md › Ensuring legibility / Conveying hierarchy` | 优先本地系统无衬线中文字体与 `tabular-nums` 等宽数字；消除 `10px` 极小字与低对比浅灰 | 不嵌入 Apple 专有 SF/NY 字体文件 |
| `layout.md › Visual hierarchy / Adaptability` | 顶部与左侧优先呈现关键范围与主操作，桌面/390px 窄屏/大屏按容器空间平滑适配 | 不照搬 macOS 窗口/菜单栏或 iPad Slide Over 原生形态 |
| `motion.md › Best practices / Providing feedback` | 统一微动效时长（`140ms`/`220ms`）与缓动曲线，全局尊重 `prefers-reduced-motion: reduce` | 不做持续装饰性动画，避免妨碍台账与大屏阅读 |
| `dark-mode.md › Best practices / Dark Mode colors` | 大厅大屏属于沉浸式远距展示场景，采用固定深色高对比语义 Token 组（`--display-*`），确保文本 `>= 7:1` | 后台与 Agent 维持高可读浅色台账风格，不增加多余的应用内明暗切换开关 |
| `lists-and-tables.md › Best practices / Content / Style` | 保持表格行高密度开关 `--row-h` 与等宽对齐数字，选中态与行级风险色条清晰可辨 | 保留 Ant Design Vue Table，不手写原生 `NSTableView` |
| `generative-ai.md › Best practices / Transparency / Inputs` | 明确 AI 状态、保留人工审批中断控制权、错误可重试且来源可追溯 | 不套用 Apple Intelligence / Liquid Glass 视觉特效 |

## 三、统一语义 Token 与 Ant Design Vue 主题映射

- **单一来源**：`frontend/packages/shared/styles/design-tokens.css` 统一接入 `@fe/admin`、`@fe/agent` 与 `@fe/display`。
- **关键对比度修复**：
  - `--color-ink-4`: `#94a3b8`（2.56:1，不合格）→ **`#596577`**（白底 **5.9:1**、浅灰底 **5.5:1**，通过 WCAG 2.2 AA）
  - `--color-nav-ink`: `#93a3bd` → **`#b4c3db`**（深靛蓝 `#16213a` 底 **9.2:1**）；`--color-nav-ink-muted: #98abc7`（**6.8:1**）
  - `--focus-ring-color: #1f6f5c`、`--focus-ring-soft: rgba(31, 111, 92, 0.24)` 与全局 `:focus-visible`
  - 大屏深色语义组 `--display-*`（正文 `#edf5f4` on `#071923` 对比度 **16.2:1**，次要文本 `#a9c5ce` **9.8:1**）
- **Ant Design Vue 映射**：`frontend/apps/admin/src/styles/antd-theme.ts` 同步更新 `colorTextTertiary: "#596577"`、`colorPrimaryHover: "#175748"`、`controlOutline: "rgba(31, 111, 92, 0.24)"`、`borderRadius: 8`、`controlHeight: 34`。
