import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import type { LocationView, WarehouseView } from '@api/generated';
import { Screen } from '@core/testing/screen';
import { masterdataScreen, pageOf, pick, select } from '../common/testing';

const ALL = ['warehouse', 'location'].flatMap((name) =>
  ['read', 'create', 'update'].map((action) => `masterdata.${name}:${action}`),
);
const warehouse: WarehouseView = {
  id: 'k1',
  code: 'KHO-01',
  name: 'Kho chính',
  warehouseType: 'STANDARD',
  orgUnitId: 'cn',
  address: null,
  status: 'ACTIVE',
};
const place = (extra: Partial<LocationView> & { id: string }): LocationView => ({
  code: extra.id.toUpperCase(),
  name: `Vị trí ${extra.id}`,
  warehouseId: 'k1',
  locationType: 'BIN',
  parentId: null,
  pickOrder: null,
  status: 'ACTIVE',
  ...extra,
});
const PLACES = [
  place({ id: 'a', locationType: 'ZONE', pickOrder: 2 }),
  place({ id: 'b', locationType: 'ZONE', pickOrder: 1 }),
  place({ id: 'k-1', locationType: 'RACK', parentId: 'a' }),
  place({ id: 'o-1', parentId: 'k-1' }),
  place({ id: 'o-2', parentId: 'k-1', pickOrder: 9 }),
];

describe('màn hình kho', () => {
  let screen: Screen;
  const url = () => TestBed.inject(Router).url;
  const codes = () => Array.from(screen.root().querySelectorAll('tbody a:not([aria-label])')).map((a) => a.textContent);

  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    screen = masterdataScreen(...ALL);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  it('thêm kho rồi mở trang chi tiết để khai vị trí', async () => {
    await screen.open('/masterdata/warehouses/new');
    await screen.type(screen.field('Mã kho'), 'KHO-01');
    await screen.type(screen.field('Tên'), 'Kho chính');
    await pick(screen, 'Đơn vị', '/api/org-units', [{ id: 'cn', code: 'CN', name: 'Chi nhánh' }]);
    await screen.click('Lưu');
    const post = screen.request('POST', '/api/warehouses');
    expect(post.request.body).toEqual({
      code: 'KHO-01',
      name: 'Kho chính',
      warehouseType: 'STANDARD',
      orgUnitId: 'cn',
      address: null,
    });
    await screen.reply(post, warehouse, 0, 201);
    expect(url()).toBe('/masterdata/warehouses/k1');
  });

  it('vị trí theo cây khu, kệ, ô; anh em xếp theo thứ tự lấy hàng, chưa khai thì đứng sau', async () => {
    await screen.open('/masterdata/warehouses/k1');
    await screen.reply(screen.request('GET', '/api/warehouses/k1'), warehouse);
    await screen.click('Vị trí');
    expect(url()).toBe('/masterdata/warehouses/k1?tab=locations');
    const list = screen.request('GET', '/api/locations');
    expect(list.request.params.get('warehouseId')).toBe('k1');
    await screen.reply(list, pageOf(PLACES));
    expect(codes()).toEqual(['B', 'A', 'K-1', 'O-2', 'O-1']);
    const add = Array.from(screen.root().querySelectorAll('tbody a[aria-label]')).map((a) => a.getAttribute('href'));
    expect(add).toContain('/masterdata/warehouses/k1/locations/new?parent=k-1');
    expect(add).toHaveLength(3);
  });

  it('kho quá nhiều vị trí thì nói rõ chỉ hiện phần đầu; tìm thì hỏi lõi', async () => {
    await screen.open('/masterdata/warehouses/k1?tab=locations');
    await screen.reply(screen.request('GET', '/api/warehouses/k1'), warehouse);
    for (let page = 0; page < 10; page++) {
      const rows = Array.from({ length: 200 }, (_, index) => place({ id: `o-${String(page)}-${String(index)}` }));
      await screen.reply(screen.request('GET', '/api/locations'), pageOf(rows, 5_000));
    }
    expect(screen.text()).toContain('Chỉ hiện 2000 dòng đầu');
    const status = screen.root().querySelector<HTMLSelectElement>('select[aria-label="Trạng thái"]')!;
    status.value = 'INACTIVE';
    status.dispatchEvent(new Event('change'));
    await screen.settle();
    const found = screen.request('GET', '/api/locations');
    expect(found.request.params.get('status')).toBe('INACTIVE');
    await screen.reply(found, pageOf([]));
    expect(screen.text('tbody')).toBe('Không có kết quả với bộ lọc này.');
  });

  it('thêm ô dưới kệ rồi về đúng thẻ vị trí; ngoài phạm vi thì hiện lý do lõi từ chối', async () => {
    await screen.open('/masterdata/warehouses/k1/locations/new?parent=a');
    await screen.reply(screen.request('GET', '/api/locations'), pageOf(PLACES));
    const types = Array.from(screen.field('Loại').querySelectorAll('option')).map((option) => option.value);
    expect(types).toEqual(['', 'RACK', 'BIN']);
    await select(screen, 'Loại', 'BIN');
    await screen.type(screen.field('Mã vị trí'), 'O-3');
    await screen.type(screen.field('Tên'), 'Ô 3');
    await screen.type(screen.field('Thứ tự lấy hàng'), '15');
    await screen.click('Lưu');
    const post = screen.request('POST', '/api/locations');
    expect(post.request.body).toEqual({
      warehouseId: 'k1',
      code: 'O-3',
      name: 'Ô 3',
      locationType: 'BIN',
      parentId: 'a',
      pickOrder: 15,
    });
    await screen.problem(post, 403, 'MEP-API-FORBIDDEN');
    expect(screen.text('[role=alert]')).toContain('Chi tiết lỗi');
    await screen.click('Lưu');
    await screen.reply(screen.request('POST', '/api/locations'), place({ id: 'o-3' }), 0, 201);
    expect(url()).toBe('/masterdata/warehouses/k1?tab=locations');
  });

  it('sửa vị trí: chọn cha đúng loại trong cùng kho, bỏ trống thứ tự', async () => {
    await screen.open('/masterdata/warehouses/k1/locations/o-2');
    await screen.reply(screen.request('GET', '/api/locations/o-2'), PLACES[4]!, 3);
    await screen.click('Sửa');
    await screen.reply(screen.request('GET', '/api/locations'), pageOf(PLACES));
    const parents = Array.from(screen.field('Thuộc vị trí').querySelectorAll('option')).map((option) => option.value);
    expect(parents).toEqual(['a', 'b', 'k-1']);
    await select(screen, 'Thuộc vị trí', 'b');
    await screen.type(screen.field('Thứ tự lấy hàng'), '');
    await screen.click('Lưu');
    const put = screen.request('PUT', '/api/locations/o-2');
    expect(put.request.headers.get('If-Match')).toBe('"3"');
    expect(put.request.body).toEqual({ name: 'Vị trí o-2', parentId: 'b', pickOrder: null, status: 'ACTIVE' });
  });
});
