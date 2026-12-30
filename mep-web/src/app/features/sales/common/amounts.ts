import { compare, isValidDecimal, multiply, roundHalfUp, sum } from '@shared/decimal/decimal';

/** Các ô của một dòng hàng bán có mặt trong phép tính. */
export interface LineNumbers {
  quantity?: unknown;
  unitPrice?: unknown;
  discountPercent?: unknown;
}

const decimal = (value: unknown): string | null => (typeof value === 'string' && isValidDecimal(value) ? value : null);

/**
 * Tiền hàng của một dòng, chưa thuế, cùng cách tính với lõi: số lượng × đơn giá làm tròn VND, trừ chiết khấu làm tròn VND. `null` khi
 * chưa đủ số. Chỉ để người lập thấy ngay; số ghi vào chứng từ do lõi tính lại lúc lưu.
 */
export function lineAmount({ quantity, unitPrice, discountPercent }: LineNumbers): string | null {
  const count = decimal(quantity);
  const price = decimal(unitPrice);
  if (count === null || price === null || compare(count, '0') < 0) {
    return null;
  }
  try {
    const gross = roundHalfUp(multiply(count, price), 0);
    const discount = roundHalfUp(multiply(gross, multiply(decimal(discountPercent) ?? '0', '-0.01')), 0);
    return sum([gross, discount]);
  } catch {
    // Số quá dài: ô nhập đã báo lỗi riêng.
    return null;
  }
}

/** Cộng tiền hàng của các dòng đã đủ số. */
export function totalAmount(lines: readonly LineNumbers[]): string {
  return sum(lines.map((line) => lineAmount(line) ?? '0'));
}
