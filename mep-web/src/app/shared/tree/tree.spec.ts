import { flattenTree, pathTo } from './tree';

const unit = (id: string, parentId: string | null) => ({ id, parentId });
const byId = (a: { id: string }, b: { id: string }) => a.id.localeCompare(b.id);

describe('cây từ danh sách phẳng', () => {
  it('cha trước, con ngay sau, anh em theo thứ tự cho trước', () => {
    const nodes = flattenTree([unit('b2', 'b'), unit('b', null), unit('a', null), unit('b1', 'b')], byId);
    expect(nodes.map(({ item, depth, hasChildren }) => [item.id, depth, hasChildren])).toEqual([
      ['a', 0, false],
      ['b', 0, true],
      ['b1', 1, false],
      ['b2', 1, false],
    ]);
  });

  it('cha không có trong danh sách thì dòng nằm ở cấp gốc, không mất', () => {
    expect(flattenTree([unit('x', 'vắng')], byId)).toEqual([{ item: unit('x', 'vắng'), depth: 0, hasChildren: false }]);
  });

  it('đường dẫn từ gốc xuống; dữ liệu khép vòng thì dừng', () => {
    const items = new Map([unit('a', null), unit('b', 'a'), unit('c', 'b')].map((item) => [item.id, item]));
    expect(pathTo(items, 'c').map(({ id }) => id)).toEqual(['a', 'b', 'c']);
    expect(pathTo(items, 'không có')).toEqual([]);
    const loop = new Map([unit('a', 'b'), unit('b', 'a')].map((item) => [item.id, item]));
    expect(pathTo(loop, 'a')).toHaveLength(2);
  });
});
