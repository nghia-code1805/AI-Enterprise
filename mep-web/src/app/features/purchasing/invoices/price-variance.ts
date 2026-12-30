import type { GoodsReceiptLineView } from '@api/generated';
import { compare, divide, isValidDecimal, multiply, roundHalfUp, subtract, sum } from '@shared/decimal/decimal';
import { formatQuantity } from '@shared/format';

/** Các số của một dòng hóa đơn có mặt trong phép so giá. */
export interface PricedLine {
  quantity: string | null;
  unitPrice: string | null;
  /** Giá trị nhập kho của số lượng này. */
  provisionalAmount: string | null;
}

const UNIT_PRICE_SCALE = 4;

const usable = (value: string | null): value is string => value !== null && isValidDecimal(value);

/**
 * Giá trị nhập kho của `quantity` đơn vị thuộc một lần nhận, như lõi chia: lên hóa đơn hết phần còn lại thì lấy hết phần tiền còn lại. Lần
 * nhận đã có hàng trả thì chỉ là số gần đúng; lõi tính lại lúc gửi duyệt.
 */
export function provisionalOf(receipt: GoodsReceiptLineView, quantity: string | null): string | null {
  const { amount, invoicedAmount, baseQuantity, invoicedQuantity, returnedQuantity, creditedQuantity } = receipt;
  if (!usable(quantity) || amount === null || invoicedAmount === null || compare(quantity, '0') <= 0) {
    return null;
  }
  const untouched = compare(returnedQuantity, '0') === 0 && compare(creditedQuantity, '0') === 0;
  return untouched && compare(sum([invoicedQuantity, quantity]), baseQuantity) === 0
    ? subtract(amount, invoicedAmount)
    : divide(multiply(amount, quantity), baseQuantity, 0);
}

/**
 * Đơn giá hóa đơn lệch bao nhiêu phần trăm so với đơn giá nhập kho, có dấu, cùng cách làm tròn với lõi (`SupplierInvoiceService`). `null`
 * khi chưa đủ số; `'any'` khi hàng nhập giá 0 mà hóa đơn có giá (luôn là lệch).
 */
export function variancePercent({ quantity, unitPrice, provisionalAmount }: PricedLine): string | null {
  if (!usable(quantity) || !usable(unitPrice) || provisionalAmount === null || compare(quantity, '0') <= 0) {
    return null;
  }
  const received = divide(provisionalAmount, quantity, UNIT_PRICE_SCALE);
  if (compare(received, '0') === 0) {
    return compare(unitPrice, '0') > 0 ? 'any' : '0';
  }
  return divide(multiply(subtract(unitPrice, received), '100'), received, UNIT_PRICE_SCALE);
}

/** Phần trăm lệch để đọc: hai số lẻ, trừ khi làm tròn vậy thì mất hẳn phần lệch. */
export function shownPercent(percent: string): string {
  const rounded = roundHalfUp(percent, 2);
  const shown = compare(rounded, '0') === 0 ? percent : rounded;
  return `${shown.startsWith('-') ? '' : '+'}${formatQuantity(shown)}%`;
}

/** Có dòng lệch quá dung sai: hóa đơn cần thêm một cấp duyệt (TK-272). Chưa biết dung sai thì chưa nói. */
export function needsExtraLevel(lines: readonly PricedLine[], tolerance: string | null): boolean {
  return (
    tolerance !== null &&
    lines.some((line) => {
      const percent = variancePercent(line);
      return percent !== null && (percent === 'any' || compare(percent.replace('-', ''), tolerance) > 0);
    })
  );
}
