import type {
  OrderLine,
  PurchaseOrder,
  PurchaseRequestView,
  ReceiptBatch,
} from '#/api/firesafety/purchase';

export type PurchaseStageKey = 'all' | 'pending' | 'approved' | 'purchasing' | 'received';
export type RowStage = Exclude<PurchaseStageKey, 'all'> | 'rejected';

export interface LineReceiptDraft {
  acceptedQuantity: number;
  lineId: number;
  producedAt: string;
  rejectedQuantity: number;
  rejectionReason: string;
}

export function derivePurchaseStage(
  req: PurchaseRequestView,
  order?: PurchaseOrder,
): { stage: RowStage; stepIndex: number } {
  if (req.status === 30) {
    return { stage: 'rejected', stepIndex: 1 };
  }
  if (req.status === 20) {
    return { stage: 'approved', stepIndex: 1 };
  }
  if (req.status === 40) {
    if (order?.status === 40) {
      return { stage: 'received', stepIndex: 3 };
    }
    return { stage: 'purchasing', stepIndex: 2 };
  }
  return { stage: 'pending', stepIndex: 0 };
}

export function buildReceiptBatches(
  lines: OrderLine[],
  drafts: Record<number, LineReceiptDraft>,
): { batches: ReceiptBatch[]; error?: string } {
  const batches: ReceiptBatch[] = [];
  for (const line of lines) {
    const remaining = Math.max(0, line.quantity - (line.inboundQuantity ?? 0));
    if (remaining <= 0) continue;
    const d = drafts[line.id];
    if (!d) continue;
    const accepted = Math.max(0, d.acceptedQuantity || 0);
    const rejected = Math.max(0, d.rejectedQuantity || 0);
    if (accepted === 0 && rejected === 0) continue;
    if (accepted + rejected > remaining) {
      return {
        batches: [],
        error: `明细行 #${line.id} 合格与拒收之和（${accepted + rejected}）不能超过待入库数量（${remaining}）`,
      };
    }
    if (rejected > 0 && !d.rejectionReason.trim()) {
      return {
        batches: [],
        error: `明细行 #${line.id} 存在拒收台数，请填写拒收原因`,
      };
    }
    batches.push({
      acceptedQuantity: accepted,
      lineId: line.id,
      producedAt: d.producedAt || undefined,
      rejectedQuantity: rejected,
      rejectionReason: rejected > 0 ? d.rejectionReason.trim() : undefined,
    });
  }
  if (!batches.length) {
    return { batches: [], error: '请至少填写一行本次入库或拒收数量' };
  }
  return { batches };
}

export function formatMoney(amount?: null | number): string {
  if (amount == null) return '—';
  return `¥${Number(amount).toFixed(2)}`;
}
