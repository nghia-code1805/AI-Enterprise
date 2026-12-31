import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import type { AccountRequestView, AssignmentView, UserSummary, UserView } from '@api/generated';
import { IDEMPOTENCY_KEY } from '@core/http';
import { pageOf, pick, select } from '@core/testing/forms';
import { ME, Screen } from '@core/testing/screen';
import { provideMepUi } from '@ui';
import { PLATFORM_ROUTES } from './platform.routes';

const assignment = (extra: Partial<AssignmentView> = {}): AssignmentView => ({
  id: 'g1',
  userId: 'u1',
  roleId: 'r1',
  roleName: 'Thủ kho',
  orgUnitId: null,
  ineffectivePermissions: 0,
  grantedBy: 'u9',
  grantedAt: '2026-12-20T02:00:00Z',
  ...extra,
});
const summary = (extra: Partial<UserSummary> = {}): UserSummary => ({
  id: 'u1',
  displayName: 'Nguyễn Văn An',
  status: 'ACTIVE',
  roles: [],
  version: 1,
  ...extra,
});
const user = (extra: Partial<UserView> = {}): UserView => ({
  id: 'u1',
  displayName: 'Nguyễn Văn An',
  status: 'ACTIVE',
  version: 1,
  ...extra,
});
const request = (extra: Partial<AccountRequestView> = {}): AccountRequestView => ({
  id: 'y1',
  accountId: null,
  completedAt: null,
  createdAt: '2026-12-28T02:00:00Z',
  displayName: 'Trần Bình',
  email: 'binh@abc.vn',
  provisioned: false,
  rejectReason: null,
  requestType: 'CREATE_USER',
  status: 'PENDING',
  userId: null,
  username: 'abc.binh',
  ...extra,
});
const unit = (id: string, parentId: string | null) => ({ id, code: id.toUpperCase(), name: `Đơn vị ${id}`, parentId });

const ADMIN = [
  'platform.user:read',
  'platform.user:update',
  'platform.user-role:read',
  'platform.user-role:create',
  'platform.user-role:cancel',
  'platform.account-request:read',
  'platform.account-request:create',
];
const DIRECTOR = ['platform.user:read', 'platform.user-role:read', 'platform.user-role:approve'];

describe('người dùng và yêu cầu tài khoản', () => {
  let screen: Screen;
  const start = (permissions: readonly string[]) => {
    screen = new Screen([{ path: 'platform', children: PLATFORM_ROUTES }], permissions, [provideMepUi()]);
  };

  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  describe('danh sách người dùng', () => {
    it('nêu vai trò và nơi có hiệu lực, người chưa có vai trò nói rõ', async () => {
      start(ADMIN);
      await screen.open('/platform/users');
      await screen.reply(
        screen.request('GET', '/api/users'),
        pageOf([
          summary({ roles: [assignment(), assignment({ id: 'g2', roleName: 'Kế toán', orgUnitId: 'cn-a' })] }),
          summary({ id: 'u2', displayName: 'Lê Chi', status: 'DISABLED' }),
        ]),
      );
      await screen.nameLabels();
      const rows = Array.from(screen.root().querySelectorAll('tbody tr')).map((row) => row.textContent);
      expect(rows[0]).toContain('Thủ kho, Kế toán · tên-cn-a');
      expect(rows[1]).toContain('Chưa có vai trò');
      expect(rows[1]).toContain('Đã khóa');
      expect(screen.root().querySelector('tbody a')?.getAttribute('href')).toBe('/platform/users/u1');
    });

    it('bộ lọc nằm trên địa chỉ trang; chọn "Chưa có vai trò" thì bỏ lọc theo vai trò', async () => {
      start(ADMIN);
      await screen.open('/platform/users?roleId=r1&status=ACTIVE');
      const first = screen.request('GET', '/api/users');
      expect(first.request.params.get('roleId')).toBe('r1');
      await screen.reply(first, pageOf([]));
      await screen.nameLabels();
      screen.root().querySelector<HTMLInputElement>('input[type="checkbox"]')!.click();
      await screen.settle();
      const { params } = screen.request('GET', '/api/users').request;
      expect(params.get('withoutRole')).toBe('true');
      expect(params.has('roleId')).toBe(false);
      expect(params.get('status')).toBe('ACTIVE');
    });

    it('thiếu quyền xem vai trò thì không có cột và bộ lọc vai trò', async () => {
      start(['platform.user:read']);
      await screen.open('/platform/users');
      await screen.reply(screen.request('GET', '/api/users'), pageOf([summary({ roles: null })]));
      expect(screen.text('thead')).not.toContain('Vai trò');
      expect(screen.root().querySelector('input[type="checkbox"]')).toBeNull();
      expect(screen.text()).not.toContain('Thêm người dùng');
    });
  });

  describe('giao vai trò', () => {
    const ROLES = '/api/users/u1/roles';
    async function openUser(rows: AssignmentView[] = [], query = ''): Promise<void> {
      await screen.open(`/platform/users/u1${query}`);
      await screen.reply(screen.request('GET', '/api/users/u1'), user());
      await screen.reply(screen.request('GET', ROLES), rows);
      await screen.nameLabels();
    }
    const units = () =>
      screen.reply(screen.request('GET', '/api/org-units'), pageOf([unit('cn', 'ct'), unit('ct', null)]));
    const radio = async (value: string) => {
      screen.root().querySelector<HTMLInputElement>(`input[type="radio"][value="${value}"]`)!.click();
      await screen.settle();
    };
    async function fill(): Promise<void> {
      await screen.click('Giao vai trò');
      await units();
      await pick(screen, 'Vai trò', '/api/roles', [{ id: 'r1', name: 'Thủ kho' }]);
    }
    const conflict = () =>
      screen.problem(screen.request('POST', ROLES), 422, 'MEP-PLT-DUTY-CONFLICT', [
        { field: 'SOD-STOCK-LEDGER', message: 'Nguyễn Văn An: Giữ kho và ghi sổ kế toán' },
      ]);

    it('không chọn sẵn nơi có hiệu lực, và buộc phải chọn', async () => {
      start(ADMIN);
      await openUser();
      expect(screen.text()).toContain('chưa làm được việc gì');
      await fill();
      expect(screen.root().querySelector('input[type="radio"]:checked')).toBeNull();
      await screen.click('Giao vai trò');
      screen.http.expectNone((r) => r.method === 'POST');
      expect(screen.text()).toContain('Hãy chọn nơi vai trò có hiệu lực');
    });

    it('giao ở một đơn vị: chọn từ cây, xong thì tải lại danh sách', async () => {
      start(ADMIN);
      await openUser();
      await fill();
      await radio('unit');
      await screen.click('Giao vai trò');
      screen.http.expectNone((r) => r.method === 'POST');
      const options = Array.from(screen.field('Đơn vị').querySelectorAll('option')).map((o) => o.value);
      expect(options.filter((value) => value !== '')).toEqual(['ct', 'cn']);
      await select(screen, 'Đơn vị', 'cn');
      await screen.click('Giao vai trò');
      const post = screen.request('POST', ROLES);
      expect(post.request.body).toEqual({ roleId: 'r1', orgUnitId: 'cn', exception: null });
      await screen.reply(post, assignment({ orgUnitId: 'cn' }), 1, 201);
      expect(screen.notifier.infos).toEqual(['Đã giao vai trò cho Nguyễn Văn An']);
      await screen.reply(screen.request('GET', ROLES), [assignment({ orgUnitId: 'cn', ineffectivePermissions: 12 })]);
      await screen.nameLabels();
      const held = screen.text('[aria-label="Vai trò đang giữ"]');
      expect(held).toContain('Thủ kho · tên-cn');
      expect(held).toContain('12 quyền của vai trò này không dùng được');
    });

    it('không tải được cây đơn vị thì nói rõ và cho thử lại', async () => {
      start(ADMIN);
      await openUser();
      await screen.click('Giao vai trò');
      await screen.problem(screen.request('GET', '/api/org-units'), 403, 'MEP-API-FORBIDDEN');
      await radio('unit');
      expect(screen.text('form')).toContain('Không tải được các đơn vị');
      await screen.click('Thử lại');
      await units();
      expect(screen.text('form')).not.toContain('Không tải được các đơn vị');
    });

    it('xung đột: quản trị thấy từng cặp và liên kết cho Giám đốc, không có ô lý do', async () => {
      start(ADMIN);
      await openUser();
      await fill();
      await radio('whole');
      await screen.click('Giao vai trò');
      await conflict();
      expect(screen.notifier.errors).toEqual([]);
      expect(screen.text('form [role="alert"]')).toContain('Giữ kho và ghi sổ kế toán');
      const link = screen.root().querySelector<HTMLInputElement>('[aria-label="Liên kết cho Giám đốc"]')!;
      expect(link.value).toBe(`${location.origin}/platform/users/u1?role=r1&unit=all`);
      expect(screen.text()).not.toContain('Lý do cho phép');
      await radio('unit');
      expect(screen.root().querySelector('[aria-label="Liên kết cho Giám đốc"]')).toBeNull();
    });

    it('Giám đốc mở liên kết: form điền sẵn, phải có lý do rồi mới giao', async () => {
      start(DIRECTOR);
      await openUser([], '?role=r1&unit=cn');
      await units();
      await screen.nameLabels();
      expect(screen.field('Đơn vị').value).toBe('cn');
      await screen.click('Giao và cho phép ngoại lệ');
      screen.http.expectNone((r) => r.method === 'POST');
      await screen.type(screen.field('Lý do cho phép'), ' Kho chỉ có một người ');
      await screen.click('Giao và cho phép ngoại lệ');
      expect(screen.request('POST', ROLES).request.body).toEqual({
        roleId: 'r1',
        orgUnitId: 'cn',
        exception: { reason: 'Kho chỉ có một người' },
      });
    });

    it('chưa xác thực hai lớp thì hỏi trước, chưa mở form', async () => {
      start(ADMIN);
      screen.mfaPermissions.set(['platform.user-role:create']);
      screen.notifier.answer = null;
      await openUser();
      await screen.click('Giao vai trò');
      expect(screen.notifier.questions).toHaveLength(1);
      expect(screen.root().querySelector('form')).toBeNull();
    });

    it('thu hồi thì hỏi lại rồi tải lại', async () => {
      start(ADMIN);
      await openUser([assignment()]);
      await screen.click('Thu hồi');
      expect(screen.notifier.questions[0]?.title).toBe('Thu hồi vai trò Thủ kho?');
      await screen.reply(screen.request('DELETE', '/api/user-roles/g1'), null, 1, 204);
      await screen.reply(screen.request('GET', ROLES), []);
      expect(screen.text()).toContain('Chưa có vai trò');
    });
  });

  describe('tài khoản của một người', () => {
    async function openAccount(view: UserView = user()): Promise<void> {
      await screen.open(`/platform/users/${view.id}`);
      await screen.reply(screen.request('GET', `/api/users/${view.id}`), view);
      await screen.reply(screen.request('GET', `/api/users/${view.id}/roles`), []);
      await screen.click('Tài khoản');
    }

    it('khóa: nói rõ mất quyền, gửi yêu cầu, tải lại hồ sơ', async () => {
      start(ADMIN);
      await openAccount();
      await screen.click('Khóa tài khoản');
      expect(screen.notifier.questions[0]?.message).toContain('một phút');
      const post = screen.request('POST', '/api/account-requests/disable');
      expect(post.request.body).toEqual({ userId: 'u1' });
      await screen.reply(post, request({ requestType: 'DISABLE_USER', userId: 'u1' }), 1, 201);
      await screen.reply(screen.request('GET', '/api/users/u1'), user({ status: 'DISABLED' }), 2);
      expect(screen.buttons()).toContain('Mở lại tài khoản');
      await screen.click('Mở lại tài khoản');
      expect(screen.request('POST', '/api/account-requests/enable').request.body).toEqual({ userId: 'u1' });
    });

    it('không khóa được chính mình', async () => {
      start(ADMIN);
      await openAccount(user({ id: ME }));
      expect(screen.buttons()).not.toContain('Khóa tài khoản');
      expect(screen.text()).toContain('cần một quản trị viên khác');
    });

    it('đổi tên gửi đúng phiên bản và giữ trạng thái', async () => {
      start(ADMIN);
      await openAccount();
      await screen.click('Đổi tên');
      await screen.type(screen.field('Tên hiển thị'), ' Nguyễn An ');
      await screen.click('Lưu');
      const put = screen.request('PUT', '/api/users/u1');
      expect(put.request.headers.get('If-Match')).toBe('"1"');
      expect(put.request.body).toEqual({ displayName: 'Nguyễn An', status: 'ACTIVE' });
      await screen.reply(put, user({ displayName: 'Nguyễn An' }), 2);
      expect(screen.text('h1')).toBe('Nguyễn An');
    });
  });

  describe('yêu cầu tài khoản', () => {
    it('danh sách nêu lý do bị từ chối và tên người bị khóa', async () => {
      start(ADMIN);
      await screen.open('/platform/account-requests');
      await screen.reply(
        screen.request('GET', '/api/account-requests'),
        pageOf([
          request({ status: 'REJECTED', rejectReason: 'Tên đã có người dùng' }),
          request({ id: 'y2', requestType: 'DISABLE_USER', userId: 'u7', username: null, displayName: null }),
        ]),
      );
      await screen.nameLabels();
      expect(screen.text('tbody')).toContain('Trần Bình (abc.binh)');
      expect(screen.text('tbody')).toContain('Tên đã có người dùng');
      expect(screen.text('tbody')).toContain('tên-u7');
      expect(screen.text('tbody')).toContain('Khóa tài khoản');
    });

    it('thêm một người: tên đăng nhập sai dạng thì không gửi; gửi xong nhập tiếp được', async () => {
      start(ADMIN);
      await screen.open('/platform/account-requests/new');
      await screen.type(screen.field('Họ và tên'), 'Trần Bình');
      await screen.type(screen.field('Tên đăng nhập'), 'trần bình');
      await screen.type(screen.field('Email'), 'binh@abc.vn');
      await screen.click('Gửi yêu cầu');
      screen.http.expectNone((r) => r.method === 'POST');
      await screen.type(screen.field('Tên đăng nhập'), 'abc.binh');
      await screen.click('Gửi yêu cầu');
      const post = screen.request('POST', '/api/account-requests');
      expect(post.request.body).toEqual({ displayName: 'Trần Bình', username: 'abc.binh', email: 'binh@abc.vn' });
      await screen.reply(post, request(), 1, 201);
      expect(screen.notifier.infos).toEqual(['Đã gửi yêu cầu cho Trần Bình']);
      expect(screen.field('Họ và tên').value).toBe('');
    });

    it('tên đã có yêu cầu thì báo ngay ở ô tên đăng nhập, giữ những gì đã nhập', async () => {
      start(ADMIN);
      await screen.open('/platform/account-requests/new');
      await screen.type(screen.field('Họ và tên'), 'Trần Bình');
      await screen.type(screen.field('Tên đăng nhập'), 'abc.binh');
      await screen.type(screen.field('Email'), 'binh@abc.vn');
      await screen.click('Gửi yêu cầu');
      await screen.problem(screen.request('POST', '/api/account-requests'), 409, 'MEP-PLT-ACCOUNT-REQUEST-DUPLICATE');
      expect(screen.field('Tên đăng nhập').getAttribute('aria-invalid')).toBe('true');
      expect(screen.field('Email').value).toBe('binh@abc.vn');
      screen.notifier.answer = null;
      await screen.go('/platform/users');
      expect(TestBed.inject(Router).url).toBe('/platform/account-requests/new');
    });

    async function drop(name: string): Promise<void> {
      const input = screen.root().querySelector<HTMLInputElement>('input[type="file"]')!;
      Object.defineProperty(input, 'files', {
        configurable: true,
        value: [new File(['username,email,display_name\r\n'], name)],
      });
      input.dispatchEvent(new Event('change', { bubbles: true }));
      await screen.settle();
    }

    it('nạp tệp: gửi thân thô có khóa chống gửi trùng, liệt kê riêng các dòng chưa nhận', async () => {
      start(ADMIN);
      await screen.open('/platform/account-requests/new');
      await screen.click('Nhiều người từ tệp');
      await drop('nguoi.xlsx');
      expect(screen.text()).toContain('Chỉ nhận tệp .csv');
      await drop('nguoi.csv');
      const post = screen.request('POST', '/api/account-requests/import');
      expect(post.request.headers.get('Content-Type')).toBe('text/csv');
      expect(post.request.context.get(IDEMPOTENCY_KEY)).toMatch(/^[0-9a-f-]{36}$/);
      await screen.reply(post, {
        created: 1,
        rejected: 1,
        lines: [
          { line: 2, outcome: 'CREATED', problem: null, username: 'abc.an' },
          { line: 3, outcome: 'INVALID', problem: 'Email sai dạng', username: 'abc.b' },
        ],
      });
      expect(screen.text('[role="tabpanel"]')).toContain('Đã nhận 1 người, 1 dòng chưa nhận.');
      const refused = screen.text('[aria-label="Các dòng chưa nhận"]');
      expect(refused).toContain('Dòng 3');
      expect(refused).toContain('Email sai dạng');
      expect(refused).not.toContain('Dòng 2');
    });
  });
});
