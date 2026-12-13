import { describe, expect, it } from 'vitest';

import { buildReceiptBatches, derivePurchaseStage } from './purchaseHelpers';

describe('purchaseHelpers', () => {
  it('derives workflow stage and step index from request and order status', () => {
    expect(derivePurchaseStage({ id: 1, modelId: 1, quantity: 2, reason: 1, requestNo: 'PR-1', status: 10 })).toEqual({
      stage: 'pending',
      stepIndex: 0,
    });
    expect(derivePurchaseStage({ id: 2, modelId: 1, quantity: 2, reason: 1, requestNo: 'PR-2', status: 30 })).toEqual({
      stage: 'rejected',
      stepIndex: 1,
    });
    expect(
      derivePurchaseStage(
        { id: 3, modelId: 1, quantity: 2, reason: 1, requestNo: 'PR-3', status: 40 },
        { id: 10, orderNumber: 'PO-10', status: 40 },
      ),
    ).toEqual({
      stage: 'received',
      stepIndex: 3,
    });
  });

  it('validates multi-line receipt batches and requires reason when rejecting', () => {
    const lines = [
      { id: 1, inboundQuantity: 1, modelId: 1, quantity: 5 },
      { id: 2, inboundQuantity: 0, modelId: 2, quantity: 2 },
    ];
    const missingReason = buildReceiptBatches(lines, {
      1: { acceptedQuantity: 2, lineId: 1, producedAt: '2026-12-01', rejectedQuantity: 1, rejectionReason: '' },
    });
    expect(missingReason.error).toContain('拒收原因');

    const valid = buildReceiptBatches(lines, {
      1: {
        acceptedQuantity: 2,
        lineId: 1,
        producedAt: '2026-12-01',
        rejectedQuantity: 1,
        rejectionReason: '瓶体凹陷',
      },
      2: { acceptedQuantity: 2, lineId: 2, producedAt: '2026-12-01', rejectedQuantity: 0, rejectionReason: '' },
    });
    expect(valid.error).toBeUndefined();
    expect(valid.batches).toHaveLength(2);
  });
});
