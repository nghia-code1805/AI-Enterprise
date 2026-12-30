import { itemColumns, SHOWN_ITEM_COLUMNS } from '@core/documents';
import { formatVnd } from '@shared/format';
import type { ItemUnitsStore, Lookups } from '@shared/lookups';
import type { MepLineColumn } from '@ui';
import { lineAmount } from './amounts';

/** Bảng hàng của báo giá và đơn bán khi nhập. */
export function pricedColumns(lookups: Lookups, units: ItemUnitsStore): readonly MepLineColumn[] {
  return [
    ...itemColumns(lookups, units),
    { field: 'unitPrice', header: 'Đơn giá', kind: 'decimal', decimal: 'unitPrice', width: '10rem' },
    { field: 'discountPercent', header: 'CK %', kind: 'decimal', decimal: 'percent', width: '6rem' },
    {
      field: 'amount',
      header: 'Tiền hàng',
      kind: 'display',
      numeric: true,
      width: '9rem',
      text: (line) => {
        const amount = lineAmount(line);
        return amount === null ? '—' : formatVnd(amount);
      },
    },
  ];
}

/** Bảng đó khi chỉ xem, thêm thuế do lõi tính. */
export const SHOWN_PRICED_COLUMNS: readonly MepLineColumn[] = [
  ...SHOWN_ITEM_COLUMNS,
  { field: 'unitPrice', header: 'Đơn giá', kind: 'decimal', decimal: 'unitPrice' },
  { field: 'discountPercent', header: 'CK %', kind: 'decimal', decimal: 'percent' },
  { field: 'amount', header: 'Tiền hàng', kind: 'decimal', decimal: 'money' },
  { field: 'vatRate', header: 'Thuế %', kind: 'decimal', decimal: 'percent' },
  { field: 'vatAmount', header: 'Tiền thuế', kind: 'decimal', decimal: 'money' },
];
