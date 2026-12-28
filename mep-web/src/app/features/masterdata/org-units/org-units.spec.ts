import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import type { OrgUnitView } from '@api/generated';
import { Screen } from '@core/testing/screen';
import { masterdataScreen, pageOf, select } from '../common/testing';
import { ALLOWED_PARENTS, childTypes } from './org-unit-types';

const unit = (extra: Partial<OrgUnitView> & { id: string }): OrgUnitView => ({
  code: extra.id.toUpperCase(),
  name: `Đơn vị ${extra.id}`,
  unitType: 'BRANCH',
  parentId: null,
  taxCode: null,
  address: null,
  phone: null,
  status: 'ACTIVE',
  ...extra,
});
const TREE = [
  unit({ id: 'cn-hn', parentId: 'pn-01' }),
  unit({ id: 'nm-01', parentId: 'cn-hn', unitType: 'FACTORY' }),
  unit({ id: 'nm-02', parentId: 'pn-01', unitType: 'FACTORY' }),
  unit({ id: 'pn-01', unitType: 'LEGAL_ENTITY', taxCode: '0100000001' }),
  unit({ id: 'px-01', parentId: 'nm-01', unitType: 'WORKSHOP' }),
  unit({ id: 'tt-01', parentId: 'px-01', unitType: 'COST_CENTER' }),
];

describe('màn hình cơ cấu tổ chức', () => {
  let screen: Screen;
  const start = (...actions: string[]) => {
    screen = masterdataScreen(...actions.map((action) => `masterdata.org-unit:${action}`));
  };
  const codes = () => Array.from(screen.root().querySelectorAll('tbody a:not([aria-label])')).map((a) => a.textContent);
  const optionsOf = (label: string) =>
    Array.from(screen.field(label).querySelectorAll('option')).map((option) => option.value);

  beforeEach(() => vi.spyOn(console, 'warn').mockImplementation(() => undefined));
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  it('vẽ cây theo thứ tự cha con; đơn vị không có cấp dưới hợp lệ thì không có nút Thêm cấp dưới', async () => {
    start('read', 'create');
    await screen.open('/masterdata/org-units');
    await screen.reply(screen.request('GET', '/api/org-units'), pageOf(TREE));
    expect(codes()).toEqual(['PN-01', 'CN-HN', 'NM-01', 'PX-01', 'TT-01', 'NM-02']);
    const add = Array.from(screen.root().querySelectorAll('tbody a[aria-label]')).map((a) => a.getAttribute('href'));
    expect(add).toHaveLength(5);
    expect(add[0]).toBe('/masterdata/org-units/new?parent=pn-01');
  });

  it('thu gọn một nhánh thì mọi dòng bên dưới ẩn, nhánh khác ở lại', async () => {
    start('read');
    await screen.open('/masterdata/org-units');
    await screen.reply(screen.request('GET', '/api/org-units'), pageOf(TREE));
    const toggle = () => screen.root().querySelector<HTMLElement>('button[aria-label$="CN-HN"]');
    toggle()?.click();
    await screen.settle();
    expect(codes()).toEqual(['PN-01', 'CN-HN', 'NM-02']);
    expect(toggle()?.getAttribute('aria-expanded')).toBe('false');
    toggle()?.click();
    await screen.settle();
    expect(codes()).toHaveLength(6);
  });

  it('đang tìm thì danh sách phẳng, mỗi dòng kèm đường dẫn từ gốc; bộ lọc nằm trên địa chỉ trang', async () => {
    start('read');
    await screen.open('/masterdata/org-units');
    await screen.reply(screen.request('GET', '/api/org-units'), pageOf(TREE));
    await screen.go('/masterdata/org-units?q=nha');
    const found = screen.request('GET', '/api/org-units');
    expect(found.request.params.get('q')).toBe('nha');
    await screen.reply(found, pageOf([TREE[1]]));
    expect(codes()).toEqual(['NM-01']);
    expect(screen.text('tbody')).toContain('PN-01 › CN-HN › NM-01');
    await screen.click('Bỏ lọc');
    expect(TestBed.inject(Router).url).toBe('/masterdata/org-units');
    expect(codes()).toHaveLength(6);
  });

  it('thêm pháp nhân: không chọn loại, có mã số thuế và địa chỉ', async () => {
    start('read', 'create');
    await screen.open('/masterdata/org-units/new');
    await screen.type(screen.field('Mã đơn vị'), 'PN-02');
    await screen.type(screen.field('Tên'), 'Công ty B');
    await screen.type(screen.field('Mã số thuế'), '0100000002');
    await screen.type(screen.field('Địa chỉ'), 'Hà Nội');
    await screen.click('Lưu');
    expect(screen.request('POST', '/api/org-units').request.body).toEqual({
      code: 'PN-02',
      name: 'Công ty B',
      unitType: 'LEGAL_ENTITY',
      parentId: null,
      taxCode: '0100000002',
      address: 'Hà Nội',
      phone: null,
    });
  });

  it('thêm cấp dưới: chỉ chọn được loại hợp lệ; địa chỉ chỉ hiện ở chi nhánh và không gửi khi đổi sang loại khác', async () => {
    start('read', 'create');
    await screen.open('/masterdata/org-units/new?parent=pn-01');
    await screen.reply(screen.request('GET', '/api/org-units'), pageOf(TREE));
    expect(optionsOf('Loại')).toEqual(['', 'BRANCH', 'FACTORY', 'DEPARTMENT', 'COST_CENTER']);
    expect(screen.text()).not.toContain('Địa chỉ');
    await select(screen, 'Loại', 'BRANCH');
    await screen.type(screen.field('Địa chỉ'), 'Đà Nẵng');
    await select(screen, 'Loại', 'FACTORY');
    expect(screen.text()).not.toContain('Địa chỉ');
    await screen.type(screen.field('Mã đơn vị'), 'NM-03');
    await screen.type(screen.field('Tên'), 'Nhà máy 3');
    await screen.click('Lưu');
    expect(screen.request('POST', '/api/org-units').request.body).toMatchObject({
      unitType: 'FACTORY',
      parentId: 'pn-01',
      address: null,
      taxCode: null,
    });
  });

  it('lõi báo cấp trên không hợp lệ khi thêm mới (ô này không hiện): lý do hiện trên trang và vẫn lưu lại được', async () => {
    start('read', 'create');
    await screen.open('/masterdata/org-units/new?parent=pn-01');
    await screen.reply(screen.request('GET', '/api/org-units'), pageOf(TREE));
    await select(screen, 'Loại', 'FACTORY');
    await screen.type(screen.field('Mã đơn vị'), 'NM-03');
    await screen.type(screen.field('Tên'), 'Nhà máy 3');
    await screen.click('Lưu');
    await screen.problem(screen.request('POST', '/api/org-units'), 422, 'MEP-MD-PARENT-INVALID');
    expect(screen.text('[role=alert]')).toContain('Chi tiết lỗi');
    await screen.click('Lưu');
    screen.request('POST', '/api/org-units');
  });

  it('chuyển cấp trên: không chọn được chính nó và cấp dưới của nó; hỏi lại rồi mới gửi', async () => {
    start('read', 'update');
    await screen.open('/masterdata/org-units/nm-01');
    await screen.reply(screen.request('GET', '/api/org-units/nm-01'), TREE[1]!);
    await screen.click('Sửa');
    await screen.reply(screen.request('GET', '/api/org-units'), pageOf(TREE));
    expect(optionsOf('Cấp trên')).toEqual(['cn-hn', 'pn-01']);
    await select(screen, 'Cấp trên', 'pn-01');
    screen.notifier.answer = null;
    await screen.click('Lưu');
    expect(screen.pending('/api/org-units/nm-01')).toHaveLength(0);
    expect(screen.notifier.questions[0]?.message).toContain('không còn');
    screen.notifier.answer = { comment: null };
    await screen.click('Lưu');
    expect(screen.request('PUT', '/api/org-units/nm-01').request.body).toMatchObject({ parentId: 'pn-01' });
  });

  it('sửa mà không chuyển cấp trên thì không hỏi', async () => {
    start('read', 'update');
    await screen.open('/masterdata/org-units/nm-01');
    await screen.reply(screen.request('GET', '/api/org-units/nm-01'), TREE[1]!);
    await screen.click('Sửa');
    await screen.type(screen.field('Tên'), 'Nhà máy Đông Anh');
    await screen.click('Lưu');
    expect(screen.notifier.questions).toHaveLength(0);
    screen.request('PUT', '/api/org-units/nm-01');
  });

  it('loại cấp dưới khớp luật của lõi', () => {
    expect(childTypes(null)).toEqual(['LEGAL_ENTITY']);
    expect(childTypes('COST_CENTER')).toEqual([]);
    expect(childTypes('FACTORY')).toEqual(['WORKSHOP', 'DEPARTMENT', 'COST_CENTER']);
    expect(ALLOWED_PARENTS.FACTORY).toEqual(['LEGAL_ENTITY', 'BRANCH']);
  });
});
