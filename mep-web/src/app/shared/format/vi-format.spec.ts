import { formatFactor, formatQuantity, formatUnitPrice, formatViDate, formatVnd } from './vi-format';

describe('vi-format', () => {
  describe('formatVnd', () => {
    it('nhóm nghìn bằng dấu chấm', () => {
      expect(formatVnd('1250000')).toBe('1.250.000');
      expect(formatVnd('-1250000')).toBe('-1.250.000');
      expect(formatVnd('0')).toBe('0');
      expect(formatVnd('1000')).toBe('1.000');
      expect(formatVnd('999')).toBe('999');
    });

    it('chính xác với số lớn hơn 2^53', () => {
      expect(formatVnd('12345678901234567890')).toBe('12.345.678.901.234.567.890');
      expect(formatVnd('9007199254740993')).toBe('9.007.199.254.740.993');
    });

    it('làm tròn HALF_UP về scale 0 (nửa ra xa số không, không phải chẵn)', () => {
      expect(formatVnd('2.5')).toBe('3');
      expect(formatVnd('-2.5')).toBe('-3');
      expect(formatVnd('3.5')).toBe('4');
      expect(formatVnd('0.5')).toBe('1');
      expect(formatVnd('-0.5')).toBe('-1');
      expect(formatVnd('0.4999')).toBe('0');
      expect(formatVnd('1234.5')).toBe('1.235');
    });

    it('không hiện "-0"', () => {
      expect(formatVnd('-0')).toBe('0');
      expect(formatVnd('-0.4')).toBe('0');
    });

    it('ném lỗi khi chuỗi không phải số thập phân', () => {
      expect(() => formatVnd('1e3')).toThrow(/không phải số thập phân hợp lệ/);
      expect(() => formatVnd('abc')).toThrow(/không phải số thập phân hợp lệ/);
    });
  });

  it('formatFactor giữ đủ 6 số lẻ của hệ số quy đổi, bỏ số 0 thừa', () => {
    expect(formatFactor('24.000000')).toBe('24');
    expect(formatFactor('0.333333')).toBe('0,333333');
  });

  describe('formatQuantity', () => {
    it('dùng dấu phẩy thập phân và bỏ số 0 thừa', () => {
      expect(formatQuantity('12.5000')).toBe('12,5');
      expect(formatQuantity('0.0001')).toBe('0,0001');
      expect(formatQuantity('1000.0000')).toBe('1.000');
      expect(formatQuantity('1234567.8900')).toBe('1.234.567,89');
      expect(formatQuantity('0')).toBe('0');
    });

    it('làm tròn HALF_UP ở 4 số lẻ', () => {
      expect(formatQuantity('1.23456')).toBe('1,2346');
      expect(formatQuantity('1.23455')).toBe('1,2346');
      expect(formatQuantity('-1.23455')).toBe('-1,2346');
      expect(formatQuantity('1.23454')).toBe('1,2345');
      expect(formatQuantity('0.00005')).toBe('0,0001');
      expect(formatQuantity('0.00004')).toBe('0');
      expect(formatQuantity('-0.00004')).toBe('0');
    });

    it('chính xác với số lớn', () => {
      expect(formatQuantity('12345678901234567890.1234')).toBe('12.345.678.901.234.567.890,1234');
    });
  });

  describe('formatUnitPrice', () => {
    it('tối đa 4 số lẻ, bỏ số 0 thừa, làm tròn HALF_UP', () => {
      expect(formatUnitPrice('25000.0000')).toBe('25.000');
      expect(formatUnitPrice('25000.5')).toBe('25.000,5');
      expect(formatUnitPrice('0.12345')).toBe('0,1235');
      expect(formatUnitPrice('-0.12345')).toBe('-0,1235');
    });
  });

  describe('formatViDate', () => {
    it('đổi thời điểm UTC sang giờ Việt Nam (+0700)', () => {
      expect(formatViDate('2026-11-30T17:30:00Z', 'datetime')).toBe('01/12/2026 00:30');
      expect(formatViDate('2026-11-30T17:30:00Z', 'date')).toBe('01/12/2026');
      expect(formatViDate('2026-11-30T16:59:59Z', 'date')).toBe('30/11/2026');
      expect(formatViDate('2026-12-31T17:00:00Z', 'date')).toBe('01/01/2027');
    });

    it('tôn trọng độ lệch múi giờ có trong chuỗi, cả dạng có và không có dấu hai chấm', () => {
      expect(formatViDate('2026-11-30T17:30:00+07:00', 'datetime')).toBe('30/11/2026 17:30');
      expect(formatViDate('2026-11-30T17:30:00+0700', 'datetime')).toBe('30/11/2026 17:30');
      expect(formatViDate('2026-11-30T17:30:00-05:00', 'datetime')).toBe('01/12/2026 05:30');
    });

    it('nhận phần giây lẻ và chuỗi không có giây', () => {
      expect(formatViDate('2026-11-30T17:30:00.123456789Z', 'datetime')).toBe('01/12/2026 00:30');
      expect(formatViDate('2026-11-30T17:30Z', 'datetime')).toBe('01/12/2026 00:30');
    });

    it('cắt giây lẻ xuống 3 chữ số, không làm tròn lên', () => {
      expect(formatViDate('2026-11-30T16:59:59.9999999Z', 'datetime')).toBe('30/11/2026 23:59');
      expect(formatViDate('2026-11-30T16:59:59.9999999999+00:00', 'datetime')).toBe('30/11/2026 23:59');
    });

    it('ngày không kèm giờ (LocalDate) giữ nguyên ngày, không dịch múi giờ', () => {
      expect(formatViDate('2026-12-01', 'date')).toBe('01/12/2026');
      expect(formatViDate('2026-12-01', 'datetime')).toBe('01/12/2026 00:00');
    });

    it('mặc định là kiểu "date"', () => {
      expect(formatViDate('2026-11-30T17:30:00Z')).toBe('01/12/2026');
    });

    it('ném lỗi khi chuỗi không phải ngày giờ ISO có múi giờ', () => {
      expect(() => formatViDate('abc')).toThrow(/không phải ngày giờ ISO-8601/);
      expect(() => formatViDate('2026-11-30T17:30:00')).toThrow(/không phải ngày giờ ISO-8601/);
      expect(() => formatViDate('2026-13-45')).toThrow(/không phải ngày giờ ISO-8601/);
      expect(() => formatViDate('2026-02-30')).toThrow(/không phải ngày giờ ISO-8601/);
    });

    it('ném lỗi khi thời điểm có ngày hoặc giờ không có thật, không cuộn sang tháng sau', () => {
      expect(() => formatViDate('2026-02-30T00:00:00Z')).toThrow(/không phải ngày giờ ISO-8601/);
      expect(() => formatViDate('2026-13-01T00:00:00Z')).toThrow(/không phải ngày giờ ISO-8601/);
      expect(() => formatViDate('2026-11-30T24:00:00Z')).toThrow(/không phải ngày giờ ISO-8601/);
      expect(() => formatViDate('2026-11-30T25:00:00Z')).toThrow(/không phải ngày giờ ISO-8601/);
      expect(() => formatViDate('2026-11-30T10:61:00Z')).toThrow(/không phải ngày giờ ISO-8601/);
    });
  });
});
