import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import type { PermissionView, RoleView } from '@api/generated';
import { APP_MODULES } from '@core/layout';
import { pageOf } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { provideMepUi } from '@ui';
import { PLATFORM_ROUTES } from '../platform.routes';

const permission = (code: string, description: string, extra: Partial<PermissionView> = {}): PermissionView => {
  const [feature = '', action = ''] = code.split(':');
  const [module = '', name = ''] = feature.split('.');
  return {
    code,
    module,
    feature: name,
    action,
    description,
    sensitive: false,
    requiresMfa: false,
    wholeTenant: false,
    ...extra,
  };
};
const CATALOG = [
  permission('inventory.stock-move:read', 'Xem phiếu kho'),
  permission('masterdata.customer:read', 'Xem khách hàng'),
  permission('masterdata.customer-credit-limit:update', 'Đặt hạn mức công nợ', {
    sensitive: true,
    requiresMfa: true,
    wholeTenant: true,
  }),
  permission('sales.order:approve', 'Duyệt đơn bán'),
  permission('sales.order:create', 'Lập đơn bán'),
  permission('sales.order:read', 'Xem đơn bán'),
];
const role = (extra: Partial<RoleView> = {}): RoleView => ({
  id: 'r1',
  name: 'Nhân viên bán hàng',
  description: 'Lập đơn',
  permissions: ['sales.order:create', 'sales.order:read'],
  holders: 3,
  inApprovalFlow: false,
  dutyConflicts: [],
  version: 1,
  ...extra,
});

const ADMIN = [
  ...['read', 'create', 'update', 'cancel'].map((action) => `platform.role:${action}`),
  'platform.user:read',
  'platform.user-role:read',
];
const DIRECTOR = ['platform.role:read', 'platform.user-role:approve'];

describe('màn hình vai trò', () => {
  let screen: Screen;
  const start = (permissions: readonly string[]) => {
    screen = new Screen([{ path: 'platform', children: PLATFORM_ROUTES }], permissions, [
      provideMepUi(),
      {
        provide: APP_MODULES,
        useValue: [
          { code: 'masterdata', label: 'Danh mục' },
          { code: 'sales', label: 'Bán hàng' },
          { code: 'inventory', label: 'Kho' },
        ],
      },
    ]);
  };
  const catalog = () => screen.reply(screen.request('GET', '/api/permissions'), CATALOG);
  async function openRole(view = role(), query = ''): Promise<void> {
    await screen.open(`/platform/roles/r1${query}`);
    await catalog();
    await screen.reply(screen.request('GET', '/api/roles/r1'), view);
  }
  const box = (description: string) =>
    Array.from(screen.root().querySelectorAll('mep-permission-list li label'))
      .find((label) => label.textContent.trim() === description)!
      .querySelector('input')!;
  const press = async (description: string) => {
    box(description).click();
    await screen.settle();
  };
  const conflict = () =>
    screen.problem(screen.request('PUT', '/api/roles/r1'), 422, 'MEP-PLT-DUTY-CONFLICT', [
      { field: 'SOD-X', message: 'Lê Bình: Giữ kho và ghi sổ kế toán' },
    ]);

  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  it('danh sách nêu số người đang giữ, tìm nằm trên địa chỉ trang', async () => {
    start(ADMIN);
    await screen.open('/platform/roles?q=ban');
    const list = screen.request('GET', '/api/roles');
    expect(list.request.params.get('q')).toBe('ban');
    await screen.reply(list, pageOf([{ id: 'r1', name: 'Bán hàng', description: null, holders: 3, version: 1 }]));
    expect(screen.text('tbody')).toContain('3');
    expect(screen.root().querySelector('tbody a')?.getAttribute('href')).toBe('/platform/roles/r1');
  });

  describe('xem', () => {
    it('chỉ liệt kê quyền đang có, theo phân hệ, có nhãn chữ cho quyền nhạy cảm', async () => {
      start(ADMIN);
      await openRole(role({ permissions: ['sales.order:read', 'masterdata.customer-credit-limit:update'] }));
      const headings = Array.from(screen.root().querySelectorAll('mep-permission-list h3')).map((h) =>
        h.textContent.replace(/\s+/g, ' ').trim(),
      );
      expect(headings).toEqual(['▾ Danh mục 1 / 2 quyền', '▾ Bán hàng 1 / 3 quyền']);
      expect(screen.text('[aria-label="Quyền Danh mục"]')).toMatch(
        /^Đặt hạn mức công nợ ?Nhạy cảm ?Cần hai lớp ?Chỉ giao toàn doanh nghiệp$/,
      );
      expect(screen.root().querySelector('mep-permission-list li input')).toBeNull();
      expect(screen.text()).toContain('3 người đang giữ');
    });

    it('vai trò tự chạm cả hai phía thì cảnh báo ngay', async () => {
      start(ADMIN);
      await openRole(role({ dutyConflicts: [{ code: 'SOD-X', title: 'Giữ kho và ghi sổ kế toán' }] }));
      expect(screen.text('[data-testid="role-conflicts"]')).toContain('Giữ kho và ghi sổ kế toán');
    });

    it('chỉ xóa được khi chưa ai giữ và không luồng duyệt nào dùng', async () => {
      start(ADMIN);
      await openRole(role({ holders: 0, inApprovalFlow: true }));
      expect(screen.buttons()).not.toContain('Xóa');
      screen.dispose();
      start(ADMIN);
      await openRole(role({ holders: 0 }));
      await screen.click('Xóa');
      const remove = screen.request('DELETE', '/api/roles/r1');
      expect(remove.request.headers.get('If-Match')).toBe('"1"');
      await screen.reply(remove, null, 1, 204);
      expect(TestBed.inject(Router).url).toBe('/platform/roles');
    });

    it('thẻ "Người đang giữ" nêu nơi có hiệu lực của đúng vai trò này', async () => {
      start(ADMIN);
      await openRole();
      await screen.click('Người đang giữ');
      const users = screen.request('GET', '/api/users');
      expect(users.request.params.get('roleId')).toBe('r1');
      const held = (roleId: string, orgUnitId: string | null) => ({ id: roleId, roleId, roleName: 'x', orgUnitId });
      await screen.reply(
        users,
        pageOf([{ id: 'u1', displayName: 'An', status: 'ACTIVE', roles: [held('r1', 'cn'), held('r2', null)] }]),
      );
      await screen.nameLabels();
      expect(screen.text('tbody')).toContain('tên-cn');
      expect(screen.text('tbody')).not.toContain('Toàn doanh nghiệp');
    });
  });

  describe('sửa', () => {
    it('chọn quyền duyệt thì chọn theo quyền xem; tóm tắt thay đổi trước khi lưu', async () => {
      start(ADMIN);
      await openRole(role({ permissions: ['inventory.stock-move:read'] }));
      await screen.click('Sửa');
      await press('Duyệt đơn bán');
      expect(box('Xem đơn bán').checked).toBe(true);
      await press('Đặt hạn mức công nợ');
      expect(box('Xem khách hàng').checked).toBe(true);
      await press('Xem phiếu kho');
      expect(screen.text('.mep-role-actions')).toContain('Thêm 4 quyền, bỏ 1 quyền');
      await screen.click('Lưu');
      expect(screen.notifier.questions[0]).toMatchObject({ title: 'Thêm 4 quyền, bỏ 1 quyền?' });
      expect(screen.notifier.questions[0]?.message).toContain('Áp dụng cho 3 người đang giữ');
      const put = screen.request('PUT', '/api/roles/r1');
      expect(put.request.headers.get('If-Match')).toBe('"1"');
      expect(put.request.body).toEqual({
        name: 'Nhân viên bán hàng',
        description: 'Lập đơn',
        permissions: [
          'masterdata.customer-credit-limit:update',
          'masterdata.customer:read',
          'sales.order:approve',
          'sales.order:read',
        ],
        exception: null,
      });
      await screen.reply(put, role({ permissions: ['sales.order:read'] }), 2);
      expect(screen.root().querySelector('form')).toBeNull();
      expect(screen.notifier.infos).toEqual(['Đã lưu vai trò']);
    });

    it('bỏ quyền xem thì hỏi; quay lại thì ô vẫn còn chọn', async () => {
      start(ADMIN);
      await openRole();
      await screen.click('Sửa');
      screen.notifier.answer = null;
      await press('Xem đơn bán');
      expect(screen.notifier.questions[0]?.message).toContain('Lập đơn bán');
      expect(box('Xem đơn bán').checked).toBe(true);
      expect(box('Lập đơn bán').checked).toBe(true);
      screen.notifier.answer = { comment: null };
      await press('Xem đơn bán');
      expect(box('Xem đơn bán').checked).toBe(false);
      expect(box('Lập đơn bán').checked).toBe(false);
    });

    it('tìm không dấu, và chỉ quyền nhạy cảm', async () => {
      start(ADMIN);
      await openRole();
      await screen.click('Sửa');
      const search = screen.root().querySelector<HTMLInputElement>('[aria-label="Tìm quyền"]')!;
      await screen.type(search, 'ban duyet');
      expect(screen.root().querySelectorAll('mep-permission-list li')).toHaveLength(1);
      await screen.type(search, 'khong co');
      expect(screen.text('mep-permission-list')).toContain('Không có quyền nào khớp bộ lọc');
      await screen.type(search, '');
      Array.from(screen.root().querySelectorAll('label'))
        .find((l) => l.textContent.includes('Chỉ quyền nhạy cảm'))!
        .querySelector('input')!
        .click();
      await screen.settle();
      expect(screen.text('mep-permission-list ul')).toContain('Đặt hạn mức công nợ');
      expect(screen.root().querySelectorAll('mep-permission-list li')).toHaveLength(1);
    });

    it('chưa đổi quyền nào thì lưu không hỏi; tên trùng thì báo ở ô tên', async () => {
      start(ADMIN);
      await openRole();
      await screen.click('Sửa');
      await screen.type(screen.field('Tên vai trò'), 'Kế toán');
      await screen.click('Lưu');
      expect(screen.notifier.questions).toEqual([]);
      await screen.problem(screen.request('PUT', '/api/roles/r1'), 409, 'MEP-PLT-ROLE-NAME-TAKEN');
      expect(screen.field('Tên vai trò').getAttribute('aria-invalid')).toBe('true');
    });

    it('đổi quyền rồi rời trang thì hỏi', async () => {
      start(ADMIN);
      await openRole();
      await screen.click('Sửa');
      await press('Duyệt đơn bán');
      screen.notifier.answer = null;
      await screen.go('/platform/users');
      expect(TestBed.inject(Router).url).toBe('/platform/roles/r1');
    });

    it('xung đột tách nhiệm: quản trị có liên kết mang đúng phần thay đổi', async () => {
      start(ADMIN);
      await openRole();
      await screen.click('Sửa');
      await press('Duyệt đơn bán');
      await press('Lập đơn bán');
      await screen.click('Lưu');
      const scrolled = vi.spyOn(Element.prototype, 'scrollIntoView');
      await conflict();
      expect(scrolled.mock.contexts).toEqual([screen.root().querySelector('.mep-conflict')]);
      expect(screen.text('form [role="alert"]')).toContain('Lê Bình: Giữ kho và ghi sổ kế toán');
      const link = screen.root().querySelector<HTMLInputElement>('[aria-label="Liên kết cho Giám đốc"]')!;
      expect(decodeURIComponent(link.value)).toBe(
        `${location.origin}/platform/roles/r1?add=sales.order:approve&drop=sales.order:create`,
      );
      await press('Duyệt đơn bán');
      expect(screen.root().querySelector('mep-director-link')).toBeNull();
    });

    it('Giám đốc không có nút Sửa, nhưng mở liên kết thì thấy phần thay đổi và phải nhập lý do', async () => {
      start(DIRECTOR);
      await openRole();
      expect(screen.buttons()).not.toContain('Sửa');
      screen.dispose();
      start(DIRECTOR);
      await openRole(role(), '?add=sales.order:approve&drop=sales.order:create');
      expect(box('Duyệt đơn bán').checked).toBe(true);
      expect(box('Lập đơn bán').checked).toBe(false);
      await screen.click('Lưu và cho phép ngoại lệ');
      screen.http.expectNone((r) => r.method === 'PUT');
      await screen.type(screen.field('Lý do cho phép'), 'Tạm thời thiếu người');
      await screen.click('Lưu và cho phép ngoại lệ');
      const put = screen.request('PUT', '/api/roles/r1');
      expect(put.request.body).toMatchObject({
        permissions: ['sales.order:approve', 'sales.order:read'],
        exception: { reason: 'Tạm thời thiếu người' },
      });
      await screen.reply(put, role(), 2);
      expect(TestBed.inject(Router).url).toBe('/platform/roles/r1');
    });
  });

  describe('thêm', () => {
    it('sao chép: điền sẵn tên và quyền, lưu xong mở trang của vai trò mới', async () => {
      start(ADMIN);
      await screen.open('/platform/roles/new?from=r1');
      await catalog();
      // Chưa có vai trò gốc thì chưa gõ được: tải xong sẽ điền cả form.
      expect(screen.root().querySelector('form')).toBeNull();
      await screen.reply(screen.request('GET', '/api/roles/r1'), role());
      expect(screen.field('Tên vai trò').value).toBe('Nhân viên bán hàng (bản sao)');
      expect(screen.text('.mep-role-actions')).toContain('Đang chọn 2 quyền');
      await press('Lập đơn bán');
      await screen.click('Lưu');
      const post = screen.request('POST', '/api/roles');
      expect(post.request.body).toEqual({
        name: 'Nhân viên bán hàng (bản sao)',
        description: 'Lập đơn',
        permissions: ['sales.order:read'],
      });
      await screen.reply(post, role({ id: 'r2', holders: 0 }), 0, 201);
      expect(TestBed.inject(Router).url).toBe('/platform/roles/r2');
      expect(screen.notifier.questions).toEqual([]);
    });
  });
});
