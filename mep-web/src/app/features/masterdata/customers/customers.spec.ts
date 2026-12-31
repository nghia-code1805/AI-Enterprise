import { computed, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router, withComponentInputBinding } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting, TestRequest } from '@angular/common/http/testing';
import { API_BASE_URL } from '@api/api-base-url';
import type { CustomerView } from '@api/generated';
import { APP_MODULES } from '@core/layout';
import { MfaGate, SessionStore } from '@core/session';
import { UpdatesService } from '@core/updates';
import { Notifier, Question, QuestionAnswer } from '@shared/notify/notifier';
import { PERMISSIONS } from '@shared/permissions';
import { provideMepUi } from '@ui';
import { NEVER, of } from 'rxjs';
import { AuthService } from '@core/auth';
import { MASTERDATA_ROUTES } from '../masterdata.routes';

const BASE = 'http://core.test';
const ME = 'u-toi';
const ALL = [
  'masterdata.customer:read',
  'masterdata.customer:create',
  'masterdata.customer:update',
  'masterdata.customer:approve',
  'masterdata.customer:cancel',
  'masterdata.customer-credit-limit:update',
  'masterdata.customer-credit-limit:approve',
  'masterdata.customer-bank-account:read',
  'masterdata.customer-bank-account:update',
];

const customer = (extra: Partial<CustomerView> = {}): CustomerView => ({
  id: 'k1',
  code: 'KH-01',
  name: 'Cơ khí A',
  taxCode: '0100000001',
  address: null,
  paymentTermDays: 30,
  creditLimit: '1000000',
  status: 'ACTIVE',
  createdBy: 'u-khac',
  updatedBy: 'u-khac',
  approvedBy: null,
  approvedAt: null,
  ...extra,
});

const pageOf = (items: unknown[]) => ({ items, page: 0, size: 20, totalItems: items.length, totalPages: 1 });

/** Màn hình khách hàng chạy thật trên HTTP giả: route, quyền, kho, form và thành phần `mep-ui` đều là bản thật. */
describe('màn hình khách hàng', () => {
  let http: HttpTestingController;
  let harness: RouterTestingHarness;
  let answer: QuestionAnswer | null;
  const permissions = signal<readonly string[]>(ALL);
  const ask = vi.fn<(question: Question) => unknown>();
  const notifier = { error: vi.fn(), info: vi.fn(), confirmConflict: vi.fn(() => NEVER), ask };
  const ensure = vi.fn(() => Promise.resolve(true));
  const requireMfa = vi.fn(() => Promise.resolve(true));

  beforeEach(async () => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    vi.clearAllMocks();
    permissions.set(ALL);
    answer = { comment: null };
    ask.mockImplementation(() => of(answer));
    ensure.mockResolvedValue(true);
    requireMfa.mockResolvedValue(true);
    TestBed.configureTestingModule({
      providers: [
        provideRouter(
          [
            { path: 'masterdata', children: MASTERDATA_ROUTES },
            { path: '**', children: [] },
          ],
          withComponentInputBinding(),
        ),
        provideHttpClient(),
        provideHttpClientTesting(),
        provideMepUi(),
        { provide: API_BASE_URL, useValue: BASE },
        { provide: Notifier, useValue: notifier },
        { provide: MfaGate, useValue: { ensure, require: requireMfa } },
        { provide: AuthService, useValue: { isAuthenticated: signal(true) } },
        { provide: UpdatesService, useValue: { watch: () => () => undefined } },
        { provide: APP_MODULES, useValue: [] },
        { provide: PERMISSIONS, useValue: computed(() => new Set(permissions())) },
        {
          provide: SessionStore,
          useValue: {
            me: signal({ userId: ME, mfa: null }),
            can: (code: string) => permissions().includes(code),
            canAnyInModule: () => true,
            ensureLoaded: () => Promise.resolve(),
          },
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    harness = await RouterTestingHarness.create();
  });

  afterEach(() => {
    TestBed.resetTestingModule();
    document.body.replaceChildren();
    vi.restoreAllMocks();
  });

  const root = () => harness.fixture.nativeElement as HTMLElement;
  const settle = async () => {
    await harness.fixture.whenStable();
    await new Promise((resolve) => setTimeout(resolve));
    await harness.fixture.whenStable();
  };
  const text = () => root().textContent.replace(/\s+/g, ' ');
  const button = (label: string) =>
    Array.from(root().querySelectorAll('button')).find((b) => b.textContent.trim() === label);
  const click = async (label: string) => {
    const found = button(label);
    if (found === undefined) {
      throw new Error(`Không thấy nút "${label}"`);
    }
    found.click();
    await settle();
  };
  const field = (label: string) => {
    const found = Array.from(root().querySelectorAll('label')).find((l) => l.textContent.trim().startsWith(label));
    return root().querySelector(`#${found?.htmlFor ?? 'khong-co'}`) as HTMLInputElement;
  };
  const fill = async (label: string, value: string) => {
    const input = field(label);
    input.value = value;
    input.dispatchEvent(new Event('input'));
    await settle();
  };
  /** Một request đang chờ của đúng phương thức và đường dẫn. */
  const request = (method: string, path: string): TestRequest =>
    http.expectOne((r) => r.method === method && r.url === `${BASE}${path}`);
  const reply = async (target: TestRequest, body: object, version = 1, status = 200) => {
    target.flush(body, { status, statusText: 'x', headers: { ETag: `"${String(version)}"` } });
    await settle();
  };
  const problem = async (target: TestRequest, status: number, code: string, errors: object[] = []) => {
    target.flush(
      { status, code, title: 'Lỗi', detail: 'Chi tiết lỗi', traceId: 'a'.repeat(32), errors },
      { status, statusText: 'x' },
    );
    await settle();
  };

  async function openDetail(view: CustomerView, tab = ''): Promise<void> {
    await harness.navigateByUrl(`/masterdata/customers/k1${tab}`);
    await settle();
    await reply(request('GET', '/api/customers/k1'), view, 3);
  }

  describe('danh sách', () => {
    it('đọc bộ lọc từ địa chỉ trang, hiện dòng với nhãn trạng thái và liên kết tới chi tiết', async () => {
      await harness.navigateByUrl('/masterdata/customers?status=DRAFT&q=co');
      await settle();
      const list = request('GET', '/api/customers');
      expect(list.request.params.get('status')).toBe('DRAFT');
      expect(list.request.params.get('q')).toBe('co');
      expect(list.request.params.get('sort')).toBe('code,asc');
      await reply(list, pageOf([customer({ status: 'DRAFT' })]));
      expect(text()).toContain('Chờ duyệt');
      expect(root().querySelector('tbody a')?.getAttribute('href')).toBe('/masterdata/customers/k1');
    });

    it('chọn trạng thái thì lọc và ghi lên địa chỉ; bỏ lọc thì trở lại', async () => {
      await harness.navigateByUrl('/masterdata/customers');
      await settle();
      await reply(request('GET', '/api/customers'), pageOf([]));
      expect(text()).toContain('Chưa có khách hàng nào.');
      const select = root().querySelector('select') as HTMLSelectElement;
      select.value = 'INACTIVE';
      select.dispatchEvent(new Event('change'));
      await settle();
      const filtered = request('GET', '/api/customers');
      expect(filtered.request.params.get('status')).toBe('INACTIVE');
      await reply(filtered, pageOf([]));
      expect(TestBed.inject(Router).url).toBe('/masterdata/customers?status=INACTIVE');
      expect(text()).toContain('Không có kết quả với bộ lọc này');
      await click('Bỏ lọc');
      expect(request('GET', '/api/customers').request.params.has('status')).toBe(false);
      expect(TestBed.inject(Router).url).toBe('/masterdata/customers');
    });

    it('thiếu quyền tạo thì không có nút Thêm', async () => {
      permissions.set(['masterdata.customer:read']);
      await harness.navigateByUrl('/masterdata/customers');
      await settle();
      expect(text()).not.toContain('Thêm khách hàng');
    });
  });

  describe('thêm mới', () => {
    beforeEach(async () => {
      await harness.navigateByUrl('/masterdata/customers/new');
      await settle();
    });

    it('gửi đúng thân, một khóa chống gửi trùng, rồi sang trang chi tiết mà không hỏi bỏ thay đổi', async () => {
      await fill('Mã khách hàng', 'KH-01');
      await fill('Tên', '  Cơ khí A ');
      await fill('Số ngày được nợ', '30');
      await click('Lưu');
      const post = request('POST', '/api/customers');
      expect(post.request.body).toEqual({
        code: 'KH-01',
        name: 'Cơ khí A',
        taxCode: null,
        address: null,
        paymentTermDays: 30,
      });
      await reply(post, customer({ status: 'DRAFT', createdBy: ME }), 0, 201);
      expect(TestBed.inject(Router).url).toBe('/masterdata/customers/k1');
      expect(ask).not.toHaveBeenCalled();
    });

    it('dữ liệu sai thì không gửi và đưa con trỏ tới ô sai đầu tiên', async () => {
      await fill('Mã khách hàng', 'có dấu cách');
      await click('Lưu');
      http.expectNone((r) => r.method === 'POST');
      expect(field('Mã khách hàng').getAttribute('aria-invalid')).toBe('true');
      expect(field('Tên').getAttribute('aria-invalid')).toBe('true');
    });

    it('lõi báo trùng mã số thuế thì lỗi hiện ở đúng ô, chữ đã gõ còn nguyên', async () => {
      await fill('Mã khách hàng', 'KH-01');
      await fill('Tên', 'Cơ khí A');
      await fill('Mã số thuế', '0100000001');
      await click('Lưu');
      await problem(request('POST', '/api/customers'), 409, 'MEP-MD-TAX-CODE-TAKEN');
      expect(field('Mã số thuế').closest('mep-field')?.textContent).toContain('Chi tiết lỗi');
      expect(field('Tên').value).toBe('Cơ khí A');
    });

    it('rời trang khi đã gõ thì hỏi; chọn ở lại thì ở lại', async () => {
      await fill('Tên', 'Cơ khí A');
      answer = null;
      await click('Hủy bỏ');
      expect(ask).toHaveBeenCalledOnce();
      expect(TestBed.inject(Router).url).toBe('/masterdata/customers/new');
    });
  });

  describe('chi tiết', () => {
    it('người tạo không thấy nút Duyệt mà thấy lý do; người khác thì duyệt được với If-Match', async () => {
      await openDetail(customer({ status: 'DRAFT', createdBy: ME }));
      expect(button('Duyệt')).toBeUndefined();
      expect(text()).toContain('cần một người khác duyệt');

      await harness.navigateByUrl('/masterdata');
      await openDetail(customer({ status: 'DRAFT' }));
      await click('Duyệt');
      const approve = request('POST', '/api/customers/k1/approve');
      expect(approve.request.headers.get('If-Match')).toBe('"3"');
      await reply(approve, customer(), 4);
      expect(text()).toContain('Đang dùng');
      expect(button('Duyệt')).toBeUndefined();
    });

    it('không đồng ý ở hộp thoại thì không gửi gì', async () => {
      await openDetail(customer());
      answer = null;
      await click('Ngừng dùng');
      http.expectNone((r) => r.method === 'POST');
    });

    it('đã duyệt: tên và mã số thuế khóa, vẫn sửa được địa chỉ; lúc sửa các nút khác tắt', async () => {
      await openDetail(customer());
      await click('Sửa');
      expect(field('Tên').disabled).toBe(true);
      expect(field('Mã số thuế').disabled).toBe(true);
      expect(button('Ngừng dùng')?.disabled).toBe(true);
      await fill('Địa chỉ', 'Hà Nội');
      await click('Lưu');
      const put = request('PUT', '/api/customers/k1');
      expect(put.request.headers.get('If-Match')).toBe('"3"');
      expect(put.request.body).toEqual({
        name: 'Cơ khí A',
        taxCode: '0100000001',
        address: 'Hà Nội',
        paymentTermDays: 30,
      });
      await reply(put, customer({ address: 'Hà Nội' }), 4);
      expect(button('Sửa')).toBeDefined();
      expect(text()).toContain('Hà Nội');
    });

    it('chỉ có quyền xem: một thẻ, không nút nào; thẻ trên địa chỉ mà không được mở thì về thẻ đầu', async () => {
      permissions.set(['masterdata.customer:read']);
      await openDetail(customer(), '?tab=bank');
      expect(root().querySelectorAll('[role=tab]')).toHaveLength(1);
      expect(root().querySelector('[role=tabpanel]')?.id).toBe('panel-info');
      expect(root().querySelectorAll('.mep-button')).toHaveLength(0);
    });

    it('không mở được thì nói lý do và cho thử lại', async () => {
      await harness.navigateByUrl('/masterdata/customers/k1');
      await settle();
      await problem(request('GET', '/api/customers/k1'), 404, 'MEP-API-NOT-FOUND');
      expect(root().querySelector('[role=alert]')?.textContent).toContain('Chi tiết lỗi');
      await click('Thử lại');
      request('GET', '/api/customers/k1');
    });
  });

  describe('hạn mức công nợ', () => {
    beforeEach(async () => {
      await openDetail(customer(), '?tab=credit');
      const list = request('GET', '/api/customer-credit-limit-changes');
      expect(list.request.params.get('customerId')).toBe('k1');
      await reply(list, pageOf([]));
    });

    it('giảm: không hỏi lý do, có hiệu lực ngay', async () => {
      await fill('Hạn mức mới', '500.000');
      expect(text()).not.toContain('Lý do tăng');
      await click('Đặt hạn mức');
      const put = request('PUT', '/api/customers/k1/credit-limit');
      expect(put.request.body).toEqual({ creditLimit: '500000', reason: null });
      await reply(put, customer({ creditLimit: '500000' }), 4);
      expect(root().querySelector('[data-testid=credit-limit]')?.textContent).toContain('500.000');
    });

    it('tăng: bắt buộc lý do; lõi trả 202 thì nói rõ là chưa đổi', async () => {
      await fill('Hạn mức mới', '2.000.000');
      await click('Gửi đề nghị tăng');
      http.expectNone((r) => r.method === 'PUT');
      await fill('Lý do tăng hạn mức', 'Khách mua thêm quý tới');
      await click('Gửi đề nghị tăng');
      const put = request('PUT', '/api/customers/k1/credit-limit');
      expect(put.request.body).toEqual({ creditLimit: '2000000', reason: 'Khách mua thêm quý tới' });
      await reply(put, customer(), 3, 202);
      expect(notifier.info).toHaveBeenCalledWith(
        expect.objectContaining({ title: 'Đã gửi đề nghị tăng hạn mức' }) as unknown,
      );
    });
  });

  describe('đề nghị', () => {
    const change = (requestedBy: string) => ({
      id: 'd1',
      partnerId: 'k1',
      partnerKind: 'CUSTOMER',
      previousName: 'Cơ khí A',
      requestedName: 'Cơ khí B',
      previousTaxCode: '0100000001',
      requestedTaxCode: '0100000001',
      reason: 'Đổi tên theo giấy phép mới',
      status: 'PENDING',
      requestedBy,
      requestedAt: '2026-12-28T03:00:00Z',
      decidedBy: null,
      decidedAt: null,
      decisionNote: null,
    });

    async function openIdentity(requestedBy: string): Promise<void> {
      await openDetail(customer(), '?tab=identity');
      await reply(request('GET', '/api/partner-identity-changes'), pageOf([change(requestedBy)]));
    }

    it('đang có đề nghị chờ thì không hiện form; người đề nghị chỉ hủy được', async () => {
      await openIdentity(ME);
      expect(button('Gửi đề nghị')).toBeUndefined();
      expect(button('Duyệt')).toBeUndefined();
      expect(button('Hủy đề nghị')).toBeDefined();
      expect(text()).toContain('Cơ khí A → Cơ khí B');
      expect(text()).not.toContain('0100000001 →');
    });

    it('người khác duyệt: lấy ETag ngay trước khi gửi, rồi tải lại cả đề nghị lẫn khách hàng', async () => {
      await openIdentity('u-khac');
      answer = { comment: 'Đúng giấy phép' };
      await click('Duyệt');
      await reply(request('GET', '/api/partner-identity-changes/d1'), change('u-khac'), 7);
      const post = request('POST', '/api/partner-identity-changes/d1/approve');
      expect(post.request.headers.get('If-Match')).toBe('"7"');
      expect(post.request.body).toEqual({ note: 'Đúng giấy phép' });
      await reply(post, { ...change('u-khac'), status: 'APPROVED' }, 8);
      request('GET', '/api/partner-identity-changes');
      await reply(request('GET', '/api/customers/k1'), customer({ name: 'Cơ khí B' }), 4);
      expect(root().querySelector('h1')?.textContent).toContain('Cơ khí B');
    });

    it('duyệt đổi tên cần hai lớp: chưa xác thực thì chưa hỏi ý kiến; từ chối thì không cần', async () => {
      await openIdentity('u-khac');
      requireMfa.mockResolvedValue(false);
      await click('Duyệt');
      expect(ask).not.toHaveBeenCalled();
      answer = null;
      await click('Từ chối');
      expect(ask).toHaveBeenCalledOnce();
    });

    it('từ chối thì hộp thoại đòi lý do 10 ký tự', async () => {
      await openIdentity('u-khac');
      answer = null;
      await click('Từ chối');
      expect(ask.mock.calls[0]?.[0].comment).toMatchObject({ required: true, minLength: 10 });
    });

    it('lập đề nghị mà không đổi gì thì báo ngay ở ô', async () => {
      await openDetail(customer(), '?tab=identity');
      await reply(request('GET', '/api/partner-identity-changes'), pageOf([]));
      expect(field('Tên mới').value).toBe('Cơ khí A');
      await fill('Lý do', 'Đổi tên theo giấy phép');
      await click('Gửi đề nghị');
      http.expectNone((r) => r.method === 'POST');
      expect(text()).toContain('chưa có gì để đổi');
    });
  });

  describe('tài khoản ngân hàng', () => {
    const account = {
      id: 't1',
      customerId: 'k1',
      bankName: 'VCB',
      accountNo: '0011',
      accountHolder: 'CO KHI A',
      status: 'ACTIVE',
      detailsChangedAt: null,
    };
    const PATH = '/api/customers/k1/bank-accounts';

    beforeEach(async () => {
      await openDetail(customer(), '?tab=bank');
      await reply(request('GET', PATH), pageOf([account]));
    });

    it('hỏi xác thực hai lớp trước khi mở form; chưa xác thực thì form không mở', async () => {
      ensure.mockResolvedValue(false);
      await click('Thêm tài khoản');
      expect(ensure).toHaveBeenCalledWith('masterdata.customer-bank-account:update');
      expect(root().querySelector('form')).toBeNull();
    });

    it('sửa trên bản đọc lại từ lõi, gửi đúng If-Match; xong thì đóng form và tải lại danh sách', async () => {
      await click('Sửa');
      await reply(request('GET', `${PATH}/t1`), { ...account, bankName: 'Vietcombank' }, 5);
      expect(field('Ngân hàng').value).toBe('Vietcombank');
      await fill('Số tài khoản', '0022');
      await click('Lưu');
      const put = request('PUT', `${PATH}/t1`);
      expect(put.request.headers.get('If-Match')).toBe('"5"');
      expect(put.request.body).toEqual({
        bankName: 'Vietcombank',
        accountNo: '0022',
        accountHolder: 'CO KHI A',
        status: 'ACTIVE',
      });
      await reply(put, { ...account, accountNo: '0022' }, 6);
      expect(root().querySelector('form')).toBeNull();
      request('GET', PATH);
    });

    it('đổi thẻ khi đang nhập dở thì hỏi', async () => {
      await click('Thêm tài khoản');
      await fill('Số tài khoản', '99');
      answer = null;
      await click('Thông tin chung');
      expect(ask).toHaveBeenCalledOnce();
      expect(root().querySelector('[role=tabpanel]')?.id).toBe('panel-bank');
    });
  });
});
