import type { FormGroup } from '@angular/forms';
import type { ItemUnitsStore, Lookups } from '@shared/lookups';
import type { MepLineColumn } from '@ui';
import { EMPTY } from 'rxjs';

/** Ba cột đầu của mọi bảng hàng mua, hàng bán khi nhập: mặt hàng, đơn vị tính theo mặt hàng, số lượng. */
export function itemColumns(lookups: Lookups, units: ItemUnitsStore): readonly MepLineColumn[] {
  return [
    {
      field: 'itemId',
      header: 'Mặt hàng',
      kind: 'lookup',
      required: true,
      refKind: 'ITEM',
      search: lookups.stockedItems,
      resolve: lookups.resolve('ITEM'),
    },
    {
      field: 'uomId',
      header: 'ĐVT',
      kind: 'select',
      required: true,
      width: '8rem',
      refKind: 'UOM',
      options: (line: FormGroup) =>
        units.options(line.controls['itemId']?.value as string | null, line.controls['uomId']?.value as string | null),
    },
    { field: 'quantity', header: 'Số lượng', kind: 'decimal', decimal: 'quantity', required: true, width: '8rem' },
  ];
}

/** Ba cột đó khi chỉ xem. */
export const SHOWN_ITEM_COLUMNS: readonly MepLineColumn[] = [
  { field: 'itemId', header: 'Mặt hàng', kind: 'lookup', refKind: 'ITEM', search: () => EMPTY },
  { field: 'uomId', header: 'ĐVT', kind: 'select', refKind: 'UOM', options: [] },
  { field: 'quantity', header: 'Số lượng', kind: 'decimal', decimal: 'quantity' },
];
