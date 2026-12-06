# 大厅三维模型资产与场景发布

平台管理员可在后台“三维模型资产”导入、列表、启停、下载和旋转预览 GLB 文件。导入只建立资产，不改变大厅场景。场景草稿可绑定已登记楼栋，明确发布后匿名大屏才读取发布快照和对应的 GLB。草稿编辑区提供独立的三维预览：先在表格选择楼栋，再在完整园区模型上点选节点或放置坐标标记；单栋模型可在地面点击放置实例。选择和放置只改变前端草稿，保存后才能发布。后台与大屏现共用 `@fe/scene3d` 的实例放置、楼栋标记、名称标签、选中着色与资源回收逻辑；相机控制与编辑交互仍各自管理。

## 数据与权限

- `lobby.model.manage` 为平台动作权限，新权限迁移时授予管理员；新菜单 `scene-models` 也由服务端播种。管理、文件读取和状态变更均需有效业务登录及该动作权限。匿名和普通业务角色不能获取模型二进制。
- `scene_type` 从已启用的系统字典读取，上传时服务端再次校验；初始值是 `campus`（完整园区）与 `building`（单栋建筑）。停用字典值后，既有资产仍可查看，但不能再使用该值上传。
- 元数据保存在 `scene_model_asset`，二进制保存在 `scene_model_blob`，均随 PostgreSQL 备份。文件不会写入容器临时目录。资产 ID、上传人、时间、SHA-256、节点索引、节点名、网格数和启停状态可追溯；列表只读取节点数量，单项详情才返回节点清单，二者都不读取二进制。
- 单文件上限 16 MiB，与 Java 容器 384 MB 堆内存匹配。服务端检查扩展名、GLB 2.0 头和块长度、JSON/BIN 块、自包含 URI、默认场景可达网格及节点索引。该检查不是完整 glTF 语义验证；操作员必须在浏览器实际预览，预览失败的资产不能用于后续发布。

## 管理接口

| 接口 | 功能 |
| --- | --- |
| `GET /api/scene-models?current=1&size=20` | 分页元数据，不含文件字节 |
| `GET /api/scene-models/{id}` | 单项详情，含节点索引与名称 |
| `POST /api/scene-models` | multipart `name`、`sceneType`、`file`，上传自包含 `.glb` |
| `GET /api/scene-models/{id}/file` | 私有 `model/gltf-binary`，`no-store`、`nosniff` |
| `PUT /api/scene-models/{id}/enabled` | JSON `{"enabled":true/false}`，启用或停用 |
| `GET /api/scene-models/usage` | 读取模型文件已用空间与总配额（字节） |
| `POST /api/scene-models/{id}/archive` | 归档已停用且未被任何草稿或发布版本引用的模型 |

## 场景草稿与发布

| 接口 | 功能 |
| --- | --- |
| `GET /api/scene-composition/buildings` | 管理员读取当前已登记楼栋 |
| `GET /api/scene-composition/draft` | 读取单份草稿、修订号和楼栋绑定 |
| `PUT /api/scene-composition/draft` | 乐观锁保存草稿；需要 `revision`、`assetId`、`bindings` |
| `POST /api/scene-composition/publish` | 用当前 `revision` 发布完整草稿 |
| `GET /api/scene-composition/active` | 管理员查看当前发布版本 |
| `GET /api/public-display/model?publicationId=…` | 匿名只读当前发布版本的 GLB，旧版本链接返回 404 |

`scene_composition_draft` 只存编辑状态；`scene_composition_publication` 保留不可变的发布快照。发布事务检查修订号、资产启用状态、所有有效楼栋的唯一绑定，以及园区模型节点是否位于默认可见场景。完整园区模型允许绑定节点或使用坐标标记；节点本身不移动、旋转或缩放。单栋模板按每栋楼的坐标、Y 轴旋转与缩放复用。停用已发布资产不会破坏当前发布快照，但会阻止后续保存或再次发布；替换模型需选新资产、保存草稿并发布新版本。

发布模型 URL 由发布版本号限定，不含私有上传人、文件名或资产管理信息。私有 `/api/scene-models/{id}/file` 仍需平台权限。公开接口返回 `Cache-Control: no-store` 和 `X-Content-Type-Options: nosniff`。

资产文件总配额默认 256 MiB，可通过 `FIRESAFETY_SCENE_MODEL_TOTAL_BYTE_LIMIT`（字节）配置，单文件仍不得超过 16 MiB。配额统计仍保留在库内的 GLB 文件，包括停用和尚由历史发布版本引用的文件。超额时拒绝新上传，不会自动清理文件。停用且无引用的资产可以手动归档：归档保留名称、原始大小、哈希、操作者和时间等审计信息，但不可恢复其 GLB 文件，也不能重新启用；需要保留源文件时应先下载。归档释放逻辑配额，不保证 PostgreSQL 数据文件立即缩小。正式上线前仍需用目标模型验证 16 MiB 限制、加载耗时与目标 ECS 性能。

## 验证边界

`GlbInspectorTest` 检查可绘制的自包含三角形、损坏长度、外部 URI 和越界索引；`SceneModelAccessTest` 检查未登录、无权限和有权限的私有文件读取；后台组件测试检查导入与草稿发布控制。`SceneModelAssetPostgresTest` 和 `SceneCompositionPostgresTest` 使用 Testcontainers 检查实际建表、二进制存取、草稿隔离、完整绑定、发布快照、匿名边界及旧链接失效。

本机独立 PostgreSQL 的链路验证已覆盖真实登录、上传最小 GLB、保存并发布、公开模型字节与源文件一致。Edge 页面已检查草稿 WebGL 画布、地面点选更新坐标、模型节点点选、未保存时禁止发布以及刷新后撤销未保存修改。本轮用一次性盒体 GLB 检查单栋模板在后台被复制为两栋实例，点击楼体选中、修改旋转/缩放和地面放置后画面与表格同步；用现有园区发布版本检查公开大屏标签和三维点选。盒体资产与未保存草稿修改已清理，当前发布版本保持不变。组件测试检查两种场景的共享组合逻辑、点选事件和重复节点防护。独立数据库和隔离端口的单栋模板发布验收使用 1,436 字节的盒体 GLB：一个模板绑定两栋楼，第二栋楼的旋转 45°、缩放 1.5；大屏读取隔离版 `release-1`，匿名 GLB 的 SHA-256 与上传样本一致，选择 2 号楼可切换公开信息。原本地大屏仍为 `release-3`。

示例模型仅用于链路验收，不能证明真实园区模型的外观、坐标、加载性能或楼栋识别准确。仍需用目标模型和实际楼栋坐标完成视觉验收，并在目标 2 GiB ECS 上验证加载性能。

### 上传边界实测

对本机回环入口后面的独立演示库，复用验收手册的 `FIRESAFETY_QA_BASE_URL`、演示管理员变量并显式设置 `FIRESAFETY_QA_ALLOW_WRITES=isolated-demo-db`，运行 `python -B tests/e2e_scene_model_capacity.py`。脚本只清理自己新建的测试资产，不发布场景。

2026-12-05：16 MiB 的自包含 GLB 通过 multipart 上传，下载的 SHA-256 一致；16 MiB + 4 字节被拒且没有增加使用量；停用并归档测试文件后，使用量回到基线且二进制无法再下载。样本是填充的三角形，不能代替真实园区的网格、纹理和 ECS 测试。

### 园区双节点浏览器复验

在全新一次性 PostgreSQL 演示库中播种两栋楼，启用示例场景并确保没有发布版本。设置 `FIRESAFETY_QA_ALLOW_WRITES=isolated-demo-db`、管理员账号/密码及浏览器工具路径，同源后台入口用 `FIRESAFETY_QA_BASE_URL`，公开大屏入口用 `FIRESAFETY_QA_DISPLAY_URL`，两者为不同的回环端口并连接同一演示业务库。运行 `node tests/e2e_campus_scene_browser.cjs`。脚本会真实发布新库的首个版本，测试后销毁该临时库；绝不能指向日常库。合成双节点模型不替代真实外观、空间位置或 ECS 性能验收。
