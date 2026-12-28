import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import type { SupplierView } from '@api/generated';
import { ME, Screen } from '@core/testing/screen';
import { masterdataScreen, pageOf, select } from '../common/testing';

const ALL = [
  ...['read', 'create', 'update', 'approve', 'cancel'].map((action) => `masterdata.supplier:${action}`),
  'masterdata.supplier-bank-account:read',
  'masterdata.supplier-bank-account:update',
  // Quyền của khách hàng không được làm hiện gì ở trang nhà cung cấp.
  'masterdata.customer-credit-limit:update',
];
const supplier = (extra: Partial<SupplierView> = {}): SupplierView => ({
  id: 'n1',
  code: 'NCC-01',
  name: 'Gỗ Bình Minh',
  taxCode: '0200000002',
  address: null,
  paymentTermDays: 45,
  rating: 4,
  status: 'ACTIVE',
  createdBy: 'u-khac',
  updatedBy: 'u-khac',
  approvedBy: 'u-2',
  approvedAt: '2026-12-20T03:00:00Z',
  ...extra,
});

/** Phần chung với khách hàng đã có `customers.spec.ts`; ở đây chỉ kiểm những gì riêng của nhà cung cấp và việc gọi đúng API. */
describe('màn hình nhà cung cấp', () => {
  let screen: Screen;
  const url = () => TestBed.inject(Router).url;
  const start = (...permissions: string[]) => {
    screen = masterdataScreen(...(permissions.length === 0 ? ALL : permissions));
  };
  const openDetail = async (view: SupplierView, tab = '') => {
    await screen.open(`/masterdata/suppliers/n1${tab}`);
    await screen.reply(screen.request('GET', '/api/suppliers/n1'), view, 3);
  };

  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  it('danh sách lọc theo trạng thái chờ duyệt, có cột đánh giá', async () => {
    start();
    await screen.open('/masterdata/suppliers?status=DRAFT');
    const list = screen.request('GET', '/api/suppliers');
    expect(list.request.params.get('status')).toBe('DRAFT');
    await screen.reply(list, pageOf([supplier({ status: 'DRAFT' })]));
    const cells = Array.from(screen.root().querySelectorAll('tbody td')).map((cell) => cell.textContent.trim());
    expect(cells).toEqual(['NCC-01', 'Gỗ Bình Minh', '0200000002', '4', 'Chờ duyệt']);
    expect(screen.text('thead')).toContain('Đánh giá');
  });

  it('nút "Nhập từ tệp" mở đúng loại, chỉ khi có cả quyền nhập tệp lẫn quyền tạo', async () => {
    const link = () => screen.root().querySelector('a[href="/imports/new/SUPPLIER"]');
    start(...ALL, 'platform.import-batch:create');
    await screen.open('/masterdata/suppliers');
    expect(link()?.textContent).toBe('Nhập từ tệp');
    screen.permissions.set(['masterdata.supplier:read', 'platform.import-batch:create']);
    await screen.settle();
    expect(link()).toBeNull();
    screen.permissions.set(ALL);
    await screen.settle();
    expect(link()).toBeNull();
  });

  it('thêm mới gửi cả đánh giá, rồi mở trang chi tiết; người vừa lập không tự duyệt được', async () => {
    start();
    await screen.open('/masterdata/suppliers/new');
    await screen.type(screen.field('Mã nhà cung cấp'), 'NCC-01');
    await screen.type(screen.field('Tên'), 'Gỗ Bình Minh');
    await screen.type(screen.field('Số ngày được nợ'), '45');
    await select(screen, 'Đánh giá', '4');
    await screen.click('Lưu');
    const post = screen.request('POST', '/api/suppliers');
    expect(post.request.body).toEqual({
      code: 'NCC-01',
      name: 'Gỗ Bình Minh',
      taxCode: null,
      address: null,
      paymentTermDays: 45,
      rating: 4,
    });
    const added = supplier({ status: 'DRAFT', createdBy: ME });
    await screen.reply(post, added, 0, 201);
    expect(url()).toBe('/masterdata/suppliers/n1');
    expect(screen.notifier.questions).toHaveLength(0);
    await screen.reply(screen.request('GET', '/api/suppliers/n1'), added, 0);
    expect(screen.buttons()).not.toContain('Duyệt');
    expect(screen.text()).toContain('Bạn đã tạo hoặc sửa nhà cung cấp này');
    expect(screen.buttons()).toContain('Hủy nhà cung cấp');
  });

  it('duyệt gửi đúng phiên bản vừa đọc', async () => {
    start();
    await openDetail(supplier({ status: 'DRAFT', approvedBy: null, approvedAt: null }));
    await screen.click('Duyệt');
    expect(screen.notifier.questions[0]?.message).toContain('đơn mua');
    const post = screen.request('POST', '/api/suppliers/n1/approve');
    expect(post.request.headers.get('If-Match')).toBe('"3"');
    await screen.reply(post, supplier(), 4);
    expect(screen.notifier.infos).toEqual(['Đã duyệt nhà cung cấp']);
    expect(screen.text()).toContain('Đang dùng');
  });

  it('không có thẻ hạn mức công nợ, kể cả khi địa chỉ trang nêu thẻ đó', async () => {
    start();
    await openDetail(supplier(), '?tab=credit');
    const tabs = Array.from(screen.root().querySelectorAll('[role=tab]')).map((tab) => tab.textContent.trim());
    expect(tabs).toEqual(['Thông tin chung', 'Đổi tên, mã số thuế', 'Tài khoản ngân hàng']);
    expect(screen.text('dl')).toContain('Đánh giá (1–5)4');
  });

  it('sửa: bỏ đánh giá thì gửi null', async () => {
    start();
    await openDetail(supplier());
    await screen.click('Sửa');
    await select(screen, 'Đánh giá', '');
    await screen.click('Lưu');
    expect(screen.request('PUT', '/api/suppliers/n1').request.body).toEqual({
      name: 'Gỗ Bình Minh',
      taxCode: '0200000002',
      address: null,
      paymentTermDays: 45,
      rating: null,
    });
  });

  it('không ngừng dùng được thì hiện từng lý do lõi trả về', async () => {
    start();
    await openDetail(supplier());
    await screen.click('Ngừng dùng');
    await screen.problem(screen.request('POST', '/api/suppliers/n1/deactivate'), 409, 'MEP-MD-IN-USE', [
      { field: 'usage', message: 'Còn 2 đơn mua chưa đóng.' },
    ]);
    expect(screen.text('[role=alert]')).toContain('Còn 2 đơn mua chưa đóng.');
  });

  it('đề nghị đổi tên gửi tới API của nhà cung cấp', async () => {
    start();
    await openDetail(supplier(), '?tab=identity');
    const list = screen.request('GET', '/api/partner-identity-changes');
    expect(list.request.params.get('partnerId')).toBe('n1');
    await screen.reply(list, pageOf([]));
    await screen.type(screen.field('Tên mới'), 'Gỗ Bình Minh Mới');
    await screen.type(screen.field('Lý do'), 'Đổi tên theo giấy phép');
    await screen.click('Gửi đề nghị');
    expect(screen.request('POST', '/api/suppliers/n1/identity-changes').request.body).toEqual({
      name: 'Gỗ Bình Minh Mới',
      taxCode: '0200000002',
      reason: 'Đổi tên theo giấy phép',
    });
  });

  it('thêm tài khoản ngân hàng: báo trước cần thêm cấp duyệt trong 7 ngày, gửi tới API của nhà cung cấp', async () => {
    start();
    await openDetail(supplier(), '?tab=bank');
    await screen.reply(screen.request('GET', '/api/suppliers/n1/bank-accounts'), pageOf([]));
    await screen.click('Thêm tài khoản');
    expect(screen.text('.mep-note')).toContain('7 ngày');
    expect(screen.field('Chủ tài khoản').value).toBe('Gỗ Bình Minh');
    await screen.type(screen.field('Ngân hàng'), 'VCB');
    await screen.type(screen.field('Số tài khoản'), '0011');
    await screen.click('Lưu');
    expect(screen.request('POST', '/api/suppliers/n1/bank-accounts').request.body).toEqual({
      bankName: 'VCB',
      accountNo: '0011',
      accountHolder: 'Gỗ Bình Minh',
    });
  });

  it('nhà cung cấp đã ngừng dùng thì không thêm tài khoản được', async () => {
    start();
    await openDetail(supplier({ status: 'INACTIVE' }), '?tab=bank');
    await screen.reply(screen.request('GET', '/api/suppliers/n1/bank-accounts'), pageOf([]));
    expect(screen.buttons()).not.toContain('Thêm tài khoản');
  });

  it('thiếu quyền xem tài khoản ngân hàng thì không có thẻ đó', async () => {
    start('masterdata.supplier:read');
    await openDetail(supplier(), '?tab=bank');
    expect(screen.root().querySelectorAll('[role=tab]')).toHaveLength(1);
    expect(screen.root().querySelectorAll('.mep-button')).toHaveLength(0);
  });
});
