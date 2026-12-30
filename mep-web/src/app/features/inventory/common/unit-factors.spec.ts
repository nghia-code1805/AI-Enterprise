import { convert } from './unit-factors';

describe('convert', () => {
  const factors = new Map([
    ['cai', '1'],
    ['thung', '24'],
    ['ta', '12'],
  ]);

  it('đổi qua đơn vị cơ sở', () => {
    expect(convert(factors, '1', 'thung', 'cai')).toBe('24.0000');
    expect(convert(factors, '1', 'thung', 'ta')).toBe('2.0000');
    expect(convert(factors, '1', 'la', 'la')).toBe('1');
  });

  it('không đổi được, hoặc ra số lẻ vô hạn thì trả null chứ không làm tròn', () => {
    expect(convert(factors, '1', 'cai', 'ta')).toBeNull();
    expect(convert(factors, '1', 'la', 'cai')).toBeNull();
  });
});
