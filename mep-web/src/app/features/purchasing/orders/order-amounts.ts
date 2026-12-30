import { compare, isValidDecimal, multiply, roundHalfUp, sum } from '@shared/decimal/decimal';

/** Các ô của một dòng đơn mua có mặt trong phép tính. */
export interface LineNumbers {
  quantity?: unknown;
  unitPrice?: unknown;
  discountAmount?: unknown;
}

const decimal = (value: unknown): string | null => (typeof value === 'string' && isValidDecimal(value) ? value : null);

/**
 * Tiền hàng của một dòng, chưa thuế, cùng cách tính với lõi: số lượng × đơn giá làm tròn VND, trừ chiết khấu. `null` khi chưa đủ số. Chỉ để
 * người lập thấy ngay; số ghi vào đơn do lõi tính lại lúc lưu.
 */
export function lineAmount({ quantity, unitPrice, discountAmount }: LineNumbers): string | null {
  const count = decimal(quantity);
  const price = decimal(unitPrice);
  if (count === null || price === null || compare(count, '0') < 0) {
    return null;
  }
  try {
    return sum([roundHalfUp(multiply(count, price), 0), multiply(decimal(discountAmount) ?? '0', '-1')]);
  } catch {
    // Số quá dài: ô nhập đã báo lỗi riêng.
    return null;
  }
}

/** Cộng tiền hàng của các dòng đã đủ số. */
export const totalAmount = (lines: readonly LineNumbers[]): string => sum(lines.map((line) => lineAmount(line) ?? '0'));
