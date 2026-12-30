import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import type { ApprovalFlowType, FlowSummary, FlowTypeWarnings, FlowView, FlowWarning } from '@api/generated';
import { pageOf, pick, select } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { provideMepUi } from '@ui';
import { PLATFORM_ROUTES } from '../platform.routes';
import { rangeText, warningText } from './flow-text';

const type = (code: string, extra: Partial<ApprovalFlowType> = {}): ApprovalFlowType => ({
  type: code,
  documentType: code,
  approvePermission: 'x:approve',
  hasAmount: true,
  required: false,
  ...extra,
});
const flow = (extra: Partial<FlowView> = {}): FlowView => ({
  id: 'f1',
  docType: 'SALES_ORDER',
  name: 'Đơn nhỏ',
  minAmount: null,
  maxAmount: '50000000',
  priority: 0,
  active: true,
  roleIds: ['r1', 'r2'],
  version: 1,
  ...extra,
});
const summary = (extra: Partial<FlowView> = {}): FlowSummary => {
  const { roleIds, ...rest } = flow(extra);
  return { ...rest, levelCount: roleIds.length };
};
const warning = (extra: Partial<FlowWarning>): FlowWarning => ({
  problem: 'AMOUNT_GAP',
  flowId: null,
  levelNo: null,
  roleId: null,
  from: null,
  to: null,
  ...extra,
});
const GAP = warning({ from: '50000000', to: '200000000' });
const TYPES = [type('SALES_ORDER'), type('LEAVE_REQUEST', { hasAmount: false }), type('PAYMENT')];

const ADMIN = ['read', 'create', 'update'].map((action) => `platform.approval-flow:${action}`);

describe('câu chữ của luồng duyệt', () => {
  it('khoảng giá trị đọc được thành lời', () => {
    expect(rangeText(null, null)).toBe('Mọi giá trị');
    expect(rangeText('0', '5000000')).toBe('Dưới 5.000.000 đ');
    expect(rangeText('5000000', null)).toBe('Từ 5.000.000 đ trở lên');
    expect(rangeText('50000000', '200000000')).toBe('Từ 50.000.000 đ đến dưới 200.000.000 đ');
  });

  it('khoảng hở: loại bắt buộc có luồng thì kẹt, loại khác thì duyệt lỏng', () => {
    const text = (required: boolean) => warningText(GAP, { hasAmount: true, required }, []).before;
    expect(text(true)).toBe(
      'Giá trị từ 50.000.000 đ đến dưới 200.000.000 đ chưa có luồng nào nhận, nên không gửi duyệt được.',
    );
    expect(text(false)).toContain('chỉ cần một người có quyền duyệt là xong');
  });

  it('luồng không bao giờ được dùng nói đúng nguyên nhân', () => {
    const unused = warning({ problem: 'FLOW_NEVER_USED', flowId: 'f1' });
    const text = (hasAmount: boolean, maxAmount: string | null) =>
      warningText(unused, { hasAmount, required: false }, [summary({ maxAmount })]).before;
    expect(text(true, null)).toContain('luồng khác luôn được chọn trước');
    expect(text(false, null)).toContain('luồng khác luôn được chọn trước');
    expect(text(false, '1000')).toContain('không có giá trị tiền');
  });
});

describe('màn hình luồng duyệt', () => {
  let screen: Screen;
  const start = (permissions: readonly string[] = ADMIN) => {
    screen = new Screen([{ path: 'platform', children: PLATFORM_ROUTES }], permissions, [provideMepUi()]);
  };
  async function overview(flows: readonly FlowSummary[], warnings: readonly FlowTypeWarnings[] = []): Promise<void> {
    await screen.reply(screen.request('GET', '/api/approval-flows/types'), TYPES);
    await screen.reply(screen.request('GET', '/api/approval-flows/coverage'), warnings as FlowTypeWarnings[]);
    await screen.reply(screen.request('GET', '/api/approval-flows'), pageOf(flows));
  }
  async function openFlow(view: FlowView, flows: readonly FlowSummary[] = [summary()]): Promise<void> {
    await screen.open('/platform/approval-flows/f1');
    await screen.reply(screen.request('GET', '/api/approval-flows/f1'), view);
    await overview(flows);
    await screen.nameLabels();
  }
  const has = (label: string) =>
    Array.from(screen.root().querySelectorAll('label')).some((l) => l.textContent.trim().startsWith(label));
  const levelIds = () => Array.from(screen.root().querySelectorAll('.mep-levels li')).length;

  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  it('loại có cảnh báo đứng trước, kèm hậu quả; loại chưa có luồng ở cuối', async () => {
    start();
    await screen.open('/platform/approval-flows');
    await overview(
      [summary(), summary({ id: 'f2', name: 'Phiếu chi', docType: 'PAYMENT', active: false })],
      [
        {
          docType: 'SALES_ORDER',
          required: false,
          warnings: [GAP, warning({ problem: 'ROLE_WITHOUT_HOLDER', flowId: 'f1', levelNo: 2, roleId: 'r2' })],
        },
      ],
    );
    await screen.nameLabels();
    expect(Array.from(screen.root().querySelectorAll('h2')).map((h) => h.textContent)).toEqual([
      'Cần xem lại',
      'Đang có luồng',
      'Duyệt một cấp',
    ]);
    const order = '[data-type="SALES_ORDER"]';
    expect(screen.text(`${order} mep-flow-warnings`)).toContain(
      'Cấp 2 của “Đơn nhỏ”: chưa có người nào đang giữ vai trò tên-r2 nên chứng từ dừng lại ở đó.',
    );
    expect(screen.text(`${order} .mep-row-list`)).toContain('Dưới 50.000.000 đ');
    expect(screen.text('[data-type="PAYMENT"]')).toContain('Ngừng dùng');
    expect(screen.root().querySelector(`${order} > a`)?.getAttribute('href')).toBe(
      '/platform/approval-flows/new?docType=SALES_ORDER',
    );
  });

  it('người chỉ xem không có nút thêm, sửa', async () => {
    start(['platform.approval-flow:read']);
    await openFlow(flow());
    expect(screen.buttons()).not.toContain('Sửa');
    expect(screen.buttons()).not.toContain('Ngừng dùng');
    expect(screen.text('ol')).toContain('tên-r1');
  });

  it('lập mới: loại chọn sẵn, gửi các cấp theo thứ tự đã sắp', async () => {
    start();
    await screen.open('/platform/approval-flows/new?docType=SALES_ORDER');
    await overview([]);
    expect(has('Độ ưu tiên')).toBe(false);
    await screen.type(screen.field('Tên luồng'), 'Đơn lớn');
    await screen.type(screen.field('Giá trị từ'), '200.000.000');
    await pick(screen, 'Cấp 1', '/api/roles', [{ id: 'gd', name: 'Giám đốc' }]);
    await screen.click('Thêm cấp duyệt');
    await pick(screen, 'Cấp 2', '/api/roles', [{ id: 'tp', name: 'Trưởng phòng' }]);
    screen.root().querySelector<HTMLElement>('[aria-label="Đưa cấp 2 lên trên"]')!.click();
    await screen.settle();
    expect(screen.text('form')).toContain('Áp dụng cho cả chứng từ đang chờ duyệt');
    await screen.click('Lưu');
    const post = screen.request('POST', '/api/approval-flows');
    expect(post.request.body).toEqual({
      docType: 'SALES_ORDER',
      name: 'Đơn lớn',
      minAmount: '200000000',
      maxAmount: null,
      priority: 0,
      active: true,
      roleIds: ['tp', 'gd'],
    });
    await screen.reply(post, flow({ id: 'f9' }), 0, 201);
    expect(TestBed.inject(Router).url).toBe('/platform/approval-flows/f9');
    expect(screen.notifier.questions).toEqual([]);
  });

  it('loại không có giá trị tiền thì không có ô khoảng giá trị; đổi loại thì ô hiện, ẩn theo', async () => {
    start();
    await screen.open('/platform/approval-flows/new?docType=LEAVE_REQUEST');
    await overview([]);
    expect(has('Giá trị từ')).toBe(false);
    await select(screen, 'Loại chứng từ', 'PAYMENT');
    expect(has('Giá trị từ')).toBe(true);
  });

  it('thiếu vai trò của một cấp thì không gửi', async () => {
    start();
    await screen.open('/platform/approval-flows/new?docType=SALES_ORDER');
    await overview([]);
    await screen.type(screen.field('Tên luồng'), 'Đơn lớn');
    await screen.click('Lưu');
    screen.http.expectNone((r) => r.method === 'POST');
    expect(screen.root().querySelectorAll('[aria-invalid="true"]')).toHaveLength(1);
    expect(document.activeElement).toBe(screen.field('Cấp 1'));
  });

  it('sửa: ô ưu tiên chỉ hiện khi loại có từ hai luồng; tên trùng báo ở ô tên; lưu xong hỏi lại cảnh báo', async () => {
    start();
    await openFlow(flow(), [summary(), summary({ id: 'f2', name: 'Đơn lớn' })]);
    await screen.click('Sửa');
    await screen.nameLabels();
    expect(levelIds()).toBe(2);
    await screen.type(screen.field('Độ ưu tiên'), '5');
    screen.root().querySelector<HTMLElement>('[aria-label="Bỏ cấp 2"]')!.click();
    await screen.settle();
    await screen.click('Lưu');
    const put = screen.request('PUT', '/api/approval-flows/f1');
    expect(put.request.headers.get('If-Match')).toBe('"1"');
    expect(put.request.body).toEqual({
      name: 'Đơn nhỏ',
      minAmount: null,
      maxAmount: '50000000',
      priority: 5,
      active: true,
      roleIds: ['r1'],
    });
    await screen.problem(put, 409, 'MEP-PLT-APPROVAL-FLOW-NAME-TAKEN');
    expect(screen.field('Tên luồng').getAttribute('aria-invalid')).toBe('true');
    await screen.click('Lưu');
    await screen.reply(screen.request('PUT', '/api/approval-flows/f1'), flow({ roleIds: ['r1'] }), 2);
    expect(screen.notifier.infos).toEqual(['Đã lưu luồng duyệt']);
    await overview(
      [summary({ roleIds: ['r1'] })],
      [{ docType: 'SALES_ORDER', required: false, warnings: [warning({ from: '50000000' })] }],
    );
    expect(screen.text('mep-flow-warnings')).toContain('Giá trị từ 50.000.000 đ trở lên chưa có luồng nào nhận');
  });

  it('ngừng dùng nhắc cả chứng từ đang chờ, và bỏ khoảng giá trị cũ mà loại này không được có', async () => {
    start();
    const old = { docType: 'LEAVE_REQUEST', maxAmount: '1000' };
    await openFlow(flow(old), [summary(old)]);
    await screen.click('Ngừng dùng');
    expect(screen.notifier.questions[0]?.message).toContain('cả chứng từ đang chờ duyệt');
    expect(screen.request('PUT', '/api/approval-flows/f1').request.body).toMatchObject({
      active: false,
      maxAmount: null,
      roleIds: ['r1', 'r2'],
    });
  });

  it('sắp lại cấp rồi rời trang thì hỏi', async () => {
    start();
    await openFlow(flow());
    await screen.click('Sửa');
    screen.root().querySelector<HTMLElement>('[aria-label="Đưa cấp 1 xuống dưới"]')!.click();
    await screen.settle();
    screen.notifier.answer = null;
    await screen.go('/platform/approval-flows');
    expect(TestBed.inject(Router).url).toBe('/platform/approval-flows/f1');
  });
});
