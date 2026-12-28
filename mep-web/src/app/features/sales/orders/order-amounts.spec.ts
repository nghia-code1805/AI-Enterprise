import { lineAmount, totalAmount } from './order-amounts';

describe('tiền hàng của dòng đơn bán', () => {
  it.each([
    ['10', '25000', null, '250000'],
    ['3', '33333.3333', null, '100000'],
    ['1', '0.5', null, '1'],
    ['2.5', '1001', '10', '2253'], // 2.502,5 làm tròn 2.503; chiết khấu 250,3 làm tròn 250
    ['1', '1000', '100', '0'],
  ])('%s × %s, chiết khấu %s = %s', (quantity, unitPrice, discountPercent, amount) => {
    expect(lineAmount({ quantity, unitPrice, discountPercent })).toBe(amount);
  });

  it('chưa đủ số thì null và không góp vào tổng', () => {
    expect(lineAmount({ quantity: '1', unitPrice: null })).toBeNull();
    expect(lineAmount({ quantity: 'abc', unitPrice: '1' })).toBeNull();
    expect(totalAmount([{ quantity: '2', unitPrice: '1000' }, { quantity: '2' }])).toBe('2000');
    expect(totalAmount([])).toBe('0');
  });
});
