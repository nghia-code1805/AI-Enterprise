import { dayBefore, isIsoDate, monthEnd, monthStart, vietnamDayStart, vietnamToday } from './dates';

describe('phép tính ngày', () => {
  it('hôm nay là ngày ở Việt Nam', () => {
    expect(vietnamToday(new Date('2026-12-27T16:59:59Z'))).toBe('2026-12-27');
    expect(vietnamToday(new Date('2026-12-27T17:00:00Z'))).toBe('2026-12-28');
  });

  it('đầu tháng, cuối tháng, lùi qua năm và tháng hai', () => {
    expect(monthStart('2027-01-15', -1)).toBe('2026-12-01');
    expect(monthEnd('2027-01-31', 1)).toBe('2027-02-28');
    expect(monthEnd('2028-02-10')).toBe('2028-02-29');
    expect(monthStart('2026-12-28', -11)).toBe('2026-01-01');
    expect(dayBefore('2027-01-01')).toBe('2026-12-31');
    expect(dayBefore('2028-03-01')).toBe('2028-02-29');
  });

  it.each([undefined, '', '2026-02-30', '2026-13-01', '28/12/2026', '2026-1-1'])('%s không phải ngày', (text) => {
    expect(isIsoDate(text)).toBe(false);
  });

  it('ngày có thật thì nhận', () => {
    expect(isIsoDate('2028-02-29')).toBe(true);
  });
});

describe('vietnamDayStart', () => {
  it('là 0 giờ ở Việt Nam, tức 17 giờ hôm trước theo giờ quốc tế; sang tháng sau vẫn đúng', () => {
    expect(vietnamDayStart('2026-12-28')).toBe('2026-12-27T17:00:00.000Z');
    expect(vietnamDayStart('2026-12-31', 1)).toBe('2026-12-31T17:00:00.000Z');
  });
});
