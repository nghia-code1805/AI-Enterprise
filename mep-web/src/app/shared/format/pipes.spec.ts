import { QuantityPipe } from './quantity.pipe';
import { UnitPricePipe } from './unit-price.pipe';
import { ViDatePipe } from './vi-date.pipe';
import { VndPipe } from './vnd.pipe';
import * as format from './index';

describe('pipe định dạng vi-VN', () => {
  describe('vnd', () => {
    const pipe = new VndPipe();

    it('định dạng tiền VND', () => {
      expect(pipe.transform('1250000')).toBe('1.250.000');
      expect(pipe.transform('2.5')).toBe('3');
    });

    it('giá trị rỗng hiện chuỗi rỗng', () => {
      expect(pipe.transform(null)).toBe('');
      expect(pipe.transform(undefined)).toBe('');
      expect(pipe.transform('')).toBe('');
    });
  });

  describe('quantity', () => {
    const pipe = new QuantityPipe();

    it('định dạng số lượng', () => {
      expect(pipe.transform('12.5000')).toBe('12,5');
      expect(pipe.transform('1.23456')).toBe('1,2346');
    });

    it('giá trị rỗng hiện chuỗi rỗng', () => {
      expect(pipe.transform(null)).toBe('');
      expect(pipe.transform(undefined)).toBe('');
      expect(pipe.transform('')).toBe('');
    });
  });

  describe('unitPrice', () => {
    const pipe = new UnitPricePipe();

    it('định dạng đơn giá', () => {
      expect(pipe.transform('25000.5000')).toBe('25.000,5');
    });

    it('giá trị rỗng hiện chuỗi rỗng', () => {
      expect(pipe.transform(null)).toBe('');
      expect(pipe.transform(undefined)).toBe('');
      expect(pipe.transform('')).toBe('');
    });
  });

  describe('viDate', () => {
    const pipe = new ViDatePipe();

    it('"date" là dd/MM/yyyy và "datetime" là dd/MM/yyyy HH:mm theo giờ Việt Nam', () => {
      expect(pipe.transform('2026-11-30T17:30:00Z', 'datetime')).toBe('01/12/2026 00:30');
      expect(pipe.transform('2026-11-30T17:30:00Z', 'date')).toBe('01/12/2026');
      expect(pipe.transform('2026-11-30T17:30:00Z')).toBe('01/12/2026');
    });

    it('giá trị rỗng hiện chuỗi rỗng', () => {
      expect(pipe.transform(null)).toBe('');
      expect(pipe.transform(undefined)).toBe('');
      expect(pipe.transform('')).toBe('');
    });
  });

  it('index.ts xuất đủ pipe và hàm định dạng', () => {
    expect(Object.keys(format).sort()).toEqual(
      [
        'QuantityPipe',
        'UnitPricePipe',
        'ViDatePipe',
        'VndPipe',
        'formatFactor',
        'formatQuantity',
        'formatUnitPrice',
        'formatViDate',
        'formatVnd',
      ].sort(),
    );
  });
});
