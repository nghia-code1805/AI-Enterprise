import { pathTo } from '@shared/tree';
import type { MepOption } from '@ui';
import type { MasterTreeItem } from './master-tree';

/**
 * Các bản ghi chọn được làm cấp trên của `self`: đang dùng, đúng loại, không phải chính nó hay cấp dưới của nó. Cấp trên hiện tại luôn có
 * trong danh sách, kể cả khi đã ngừng dùng, để ô chọn không hiện nhầm thành một bản ghi khác.
 */
export function parentOptions<T extends MasterTreeItem>(
  items: readonly T[],
  self: MasterTreeItem,
  fits: (item: T) => boolean,
): MepOption[] {
  const byId = new Map(items.map((item) => [item.id, item]));
  return items
    .filter(
      (item) =>
        item.id === self.parentId ||
        (item.status === 'ACTIVE' && fits(item) && !pathTo(byId, item.id).some(({ id }) => id === self.id)),
    )
    .map(({ id, code, name }) => ({ value: id, label: `${code} · ${name}` }));
}
