# 收货、巡检与到期待办

## 收货入库

采购员或管理员先查询 `GET /api/purchase-orders/{id}/lines`，再向 `POST /api/purchase-orders/{id}/receive` 登记本批到货。后台采购单提供分批入库入口，收货历史由 `GET /api/purchase-orders/{id}/receipts` 返回。

```json
{
  "lines": [{"lineId": 41, "producedAt": "2026-01-12"}]
}
```

上述 `lines` 形式保留给既有调用方，表示一次入完所有待收数量。分批入库使用 `receiptKey` 和 `batches`，可为同一明细登记多个生产日期。生产日期必填且不得晚于收货日。报废期限为生产日期加型号的使用年限，已超龄器材无法入库。

```json
{
  "receiptKey": "2b7dda1d-3d8f-44e2-a1a4-7bbb7a5dc501",
  "batches": [
    {"lineId": 41, "producedAt": "2026-01-12", "acceptedQuantity": 3, "rejectedQuantity": 0},
    {"lineId": 41, "producedAt": "2026-01-19", "acceptedQuantity": 0, "rejectedQuantity": 1, "rejectionReason": "铭牌信息与订单不符"}
  ]
}
```

合格数量逐台生成编号，退回数量记入批次历史并继续计入待收。收齐后采购单进入「已入库」。同单同 `receiptKey` 以相同参数重试时返回原结果。旧 `lines` 形式重复收货仍会被拒绝。成功响应继续包含 `orderNumber`、`generated`、`equipmentNumbers` 和 `status`。

旧版曾用收货日代填生产日。升级不改动历史日期。请先导出需复核的采购器材，再通过实物铭牌或原始验收记录核对生产日期和报废期限。

## 巡检与维保

从待办进入巡检时向 `POST /api/inspections/create` 提交 `itemId`、`todoId` 和 `result`。结果取 `1`（正常）或 `2`（异常）。异常时必填 `anomalyDesc`，最多 500 个字符。服务根据登录身份记录巡检人。

巡检记录与待办在同一事务内更新。正常巡检推进下次检验日期。异常巡检创建整改记录并暂停计入可用台数，响应附带 `remediationId`。可提交 `photoBase64` 留存 JPEG 或 PNG 原始证据。同一待办重复提交会被拒绝。手工登记巡检时可省略 `todoId`。普通待办处理入口拒绝直接关闭巡检待办。处置和复验流程见 [企业功能验收](ENTERPRISE_WORKFLOWS.md)。

完成维保仅允许从维保中操作，恢复在用需要已有点位。完成动作按型号周期推进维保日期，原巡检日期继续有效。

## 超期待办分页

定时和手动扫描按同一顺序锁定候选器材，使用锁定后的当前日期生成待办。巡检或维保推进截止日后，扫描不会按旧日期重建待办。

使用 `GET /api/todos/page?overdue=true&current=1&size=50` 查询超期待办。查询范围为待处理、截止日严格早于服务端当天的待办。响应 `data.total` 为整个过滤结果的条数，`data.records` 为本页记录。今日到期仍属临期，进入下一日才算超期。
