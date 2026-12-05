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

当前资产没有删除或总量配额。正式导入大批量模型前，需要确定归档与容量策略，并用目标模型验证 16 MiB 限制和浏览器加载耗时；不能仅凭最小示例模型判定真实园区模型可用。

## 验证边界

`GlbInspectorTest` 检查可绘制的自包含三角形、损坏长度、外部 URI 和越界索引；`SceneModelAccessTest` 检查未登录、无权限和有权限的私有文件读取；后台组件测试检查导入与草稿发布控制。`SceneModelAssetPostgresTest` 和 `SceneCompositionPostgresTest` 使用 Testcontainers 检查实际建表、二进制存取、草稿隔离、完整绑定、发布快照、匿名边界及旧链接失效。

本机独立 PostgreSQL 的链路验证已覆盖真实登录、上传最小 GLB、保存并发布、公开模型字节与源文件一致。Edge 页面已检查草稿 WebGL 画布、地面点选更新坐标、模型节点点选、未保存时禁止发布以及刷新后撤销未保存修改。本轮用一次性盒体 GLB 检查单栋模板在后台被复制为两栋实例，点击楼体选中、修改旋转/缩放和地面放置后画面与表格同步；用现有园区发布版本检查公开大屏标签和三维点选。盒体资产与未保存草稿修改已清理，当前发布版本保持不变。组件测试检查两种场景的共享组合逻辑、点选事件和重复节点防护。示例模型仅用于链路验收，不能证明真实园区模型的外观、坐标、加载性能或楼栋识别准确。仍需用目标模型和实际楼栋坐标完成视觉验收，并在目标 2 GiB ECS 上验证加载性能。
