/** Bản ghi có cấp trên cùng loại (đơn vị tổ chức, vị trí kho). */
export interface TreeItem {
  id: string;
  parentId: string | null;
}

export interface TreeNode<T> {
  item: T;
  /** 0 là gốc. */
  depth: number;
  hasChildren: boolean;
}

/**
 * Xếp một danh sách phẳng thành thứ tự đọc của cây (cha trước, con ngay sau), anh em sắp theo `compare`. Bản ghi có cha không nằm
 * trong danh sách vẫn hiện, ở cấp gốc, để không dòng nào biến mất.
 */
export function flattenTree<T extends TreeItem>(items: readonly T[], compare: (a: T, b: T) => number): TreeNode<T>[] {
  const ids = new Set(items.map((item) => item.id));
  const children = new Map<string | null, T[]>();
  for (const item of items) {
    const parent = item.parentId !== null && ids.has(item.parentId) ? item.parentId : null;
    children.set(parent, [...(children.get(parent) ?? []), item]);
  }
  const nodes: TreeNode<T>[] = [];
  const visit = (parent: string | null, depth: number): void => {
    for (const item of [...(children.get(parent) ?? [])].sort(compare)) {
      nodes.push({ item, depth, hasChildren: children.has(item.id) });
      visit(item.id, depth + 1);
    }
  };
  visit(null, 0);
  return nodes;
}

/** Các bản ghi từ gốc xuống tới `id`, kể cả nó. Dữ liệu khép vòng thì dừng, không lặp mãi. */
export function pathTo<T extends TreeItem>(items: ReadonlyMap<string, T>, id: string): T[] {
  const path: T[] = [];
  let current = items.get(id);
  while (current !== undefined && !path.includes(current)) {
    path.unshift(current);
    current = current.parentId === null ? undefined : items.get(current.parentId);
  }
  return path;
}
