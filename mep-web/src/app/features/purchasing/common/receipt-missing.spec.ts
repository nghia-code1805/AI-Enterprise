import type { GoodsReceiptLineView } from '@api/generated';
import { missingStep } from './receipt-missing';

const receipt = (extra: Partial<GoodsReceiptLineView>) =>
  ({
    baseQuantity: '100',
    returnedQuantity: '0',
    invoicedQuantity: '0',
    creditedQuantity: '0',
    state: null,
    ...extra,
  }) as GoodsReceiptLineView;

describe('bước còn thiếu của một lần nhận hàng', () => {
  it.each([
    [{ state: 'AWAITING_INVOICE' }, 'Chờ hóa đơn cho 100'],
    [{ state: 'AWAITING_INVOICE', returnedQuantity: '10', invoicedQuantity: '50' }, 'Chờ hóa đơn cho 40'],
    [
      { state: 'AWAITING_RETURN', invoicedQuantity: '100', creditedQuantity: '10', returnedQuantity: '4' },
      'Đã giảm công nợ 10, chờ xuất trả 6',
    ],
    [
      { state: 'AWAITING_CREDIT_NOTE', invoicedQuantity: '100', returnedQuantity: '12.5', creditedQuantity: '2.5' },
      'Đã trả 12,5, chờ hóa đơn điều chỉnh cho 10',
    ],
    [{ invoicedQuantity: '100' }, 'Đủ chứng từ'],
  ] as const)('%j → %s', (extra, expected) => {
    expect(missingStep(receipt(extra))).toBe(expected);
  });
});
