import type { RfqSupplierView, RfqView } from '@api/generated';
import { compare } from '@shared/decimal/decimal';

export interface ComparedPrice {
  supplierId: string;
  /** `null` là nơi này không báo dòng đó, hoặc người xem không được thấy giá. */
  unitPrice: string | null;
  lowest: boolean;
}

export interface ComparedLine {
  id: string;
  itemId: string;
  uomId: string;
  quantity: string;
  prices: readonly ComparedPrice[];
}

const smallest = (values: readonly (string | null)[]): string | null =>
  values.reduce(
    (least, value) => (value === null || (least !== null && compare(least, value) <= 0) ? least : value),
    null,
  );

/** Giá thấp nhất chỉ có nghĩa khi có ít nhất hai nơi báo; bằng nhau thì cùng là thấp nhất. */
function lowestOf(values: readonly (string | null)[]): (value: string | null) => boolean {
  const least = values.filter((value) => value !== null).length < 2 ? null : smallest(values);
  return (value) => value !== null && least !== null && compare(value, least) === 0;
}

/** Bảng so sánh: mỗi dòng hàng một hàng, giá của từng nơi theo đúng thứ tự `suppliers`. */
export function comparePrices({ lines, suppliers }: Pick<RfqView, 'lines' | 'suppliers'>): readonly ComparedLine[] {
  const quoted = suppliers.map(
    ({ quotes }) => new Map(quotes.map(({ rfqLineId, unitPrice }) => [rfqLineId, unitPrice])),
  );
  return lines.map(({ id, itemId, uomId, quantity }) => {
    const prices = quoted.map((quotes) => quotes.get(id) ?? null);
    const isLowest = lowestOf(prices);
    return {
      id,
      itemId,
      uomId,
      quantity,
      prices: suppliers.map(({ supplierId }, i) => {
        const unitPrice = prices[i] ?? null;
        return { supplierId, unitPrice, lowest: isLowest(unitPrice) };
      }),
    };
  });
}

/** Các nơi có tổng thấp nhất, chỉ xét nơi đã báo đủ mọi dòng. */
export function lowestTotals(suppliers: readonly RfqSupplierView[]): ReadonlySet<string> {
  const isLowest = lowestOf(suppliers.map(({ amount }) => amount));
  return new Set(suppliers.filter(({ amount }) => isLowest(amount)).map(({ supplierId }) => supplierId));
}
