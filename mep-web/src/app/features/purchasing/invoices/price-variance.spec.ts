import type { GoodsReceiptLineView } from '@api/generated';
import { needsExtraLevel, provisionalOf, shownPercent, variancePercent } from './price-variance';

const receipt = (extra: Partial<GoodsReceiptLineView> = {}) =>
  ({
    amount: '1000',
    invoicedAmount: '0',
    baseQuantity: '3',
    invoicedQuantity: '0',
    returnedQuantity: '0',
    creditedQuantity: '0',
    ...extra,
  }) as GoodsReceiptLineView;

describe('lệch giá giữa hóa đơn và lần nhận hàng', () => {
  it('giá trị nhập kho chia theo số lượng, lên hóa đơn hết thì lấy hết phần còn lại', () => {
    expect(provisionalOf(receipt(), '1')).toBe('333');
    expect(provisionalOf(receipt({ invoicedQuantity: '2', invoicedAmount: '667' }), '1')).toBe('333');
    expect(provisionalOf(receipt({ invoicedQuantity: '1', invoicedAmount: '333' }), '2')).toBe('667');
    expect(provisionalOf(receipt(), '3')).toBe('1000');
    expect(provisionalOf(receipt(), null)).toBeNull();
    expect(provisionalOf(receipt(), '0')).toBeNull();
    expect(provisionalOf(receipt({ amount: null }), '1')).toBeNull();
  });

  it.each([
    [{ quantity: '10', unitPrice: '21000', provisionalAmount: '200000' }, '5.0000'],
    [{ quantity: '10', unitPrice: '19000', provisionalAmount: '200000' }, '-5.0000'],
    [{ quantity: '3', unitPrice: '333.3333', provisionalAmount: '1000' }, '0.0000'],
    [{ quantity: '1', unitPrice: '5', provisionalAmount: '0' }, 'any'],
    [{ quantity: '1', unitPrice: '0', provisionalAmount: '0' }, '0'],
    [{ quantity: 'abc', unitPrice: '5', provisionalAmount: '10' }, null],
    [{ quantity: '1', unitPrice: null, provisionalAmount: '10' }, null],
  ])('%j → %s', (line, expected) => {
    expect(variancePercent(line)).toBe(expected);
  });

  it('phần trăm để đọc có hai số lẻ, không làm mất phần lệch rất nhỏ', () => {
    expect(['2.1053', '-5.0000', '0.0012'].map(shownPercent)).toEqual(['+2,11%', '-5%', '+0,0012%']);
  });

  it('chỉ vượt hẳn dung sai mới cần thêm cấp duyệt', () => {
    const higher = [{ quantity: '10', unitPrice: '21000', provisionalAmount: '200000' }];
    const lower = [{ quantity: '10', unitPrice: '18000', provisionalAmount: '200000' }];
    expect(needsExtraLevel(higher, '5')).toBe(false);
    expect(needsExtraLevel(higher, '4.9')).toBe(true);
    expect(needsExtraLevel(lower, '5')).toBe(true);
    expect(needsExtraLevel(higher, null)).toBe(false);
    expect(needsExtraLevel([{ quantity: '1', unitPrice: '5', provisionalAmount: '0' }], '50')).toBe(true);
  });
});
