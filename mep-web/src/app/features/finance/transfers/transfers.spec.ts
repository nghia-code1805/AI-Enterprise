import type { TransferCandidateView, TransferOrderView } from '@api/generated';
import { linkTo } from '@core/testing/documents';
import { pageOf } from '@core/testing/forms';
import { ME, Screen } from '@core/testing/screen';
import { answerAccounts, BANK, financeScreen } from '../common/finance-screen';

const ID = '01900000-0000-7000-8000-0000000000f1';
const URL = `/api/transfer-orders/${ID}`;
const ACCOUNTANT = [
  'finance.transfer-order:read',
  'finance.transfer-order:create',
  'finance.transfer-order:export',
  'finance.cash-account:read',
  'finance.payment:read',
];
const CHIEF = ['finance.transfer-order:read', 'finance.transfer-order:cancel', 'finance.payment:read'];

const candidate = (extra: Partial<TransferCandidateView> = {}): TransferCandidateView => ({
  paymentId: 'pc1',
  docNo: 'PC-2026-000001',
  docDate: '2026-12-05',
  kind: 'SUPPLIER',
  payeeName: 'Thép Đông Á',
  amount: '1000000',
  description: 'Trả đợt 1',
  ...extra,
});

const order = (extra: Partial<TransferOrderView> = {}): TransferOrderView => ({
  id: ID,
  code: 'LCT-2026-000001',
  cashAccountId: BANK,
  kind: 'SUPPLIER',
  orderDate: '2026-12-06',
  status: 'OPEN',
  cancelReason: null,
  total: '3000000',
  lines: [
    {
      id: 'd1',
      lineNo: 1,
      paymentId: 'pc1',
      paymentNo: 'PC-2026-000001',
      payeeName: 'Thép Đông Á',
      amount: '1000000',
      status: 'ACTIVE',
      failReason: null,
    },
  ],
  exports: [],
  exportBlockedReason: null,
  cancelBlockedReason: null,
  failBlockedReason: null,
  version: 1,
  ...extra,
});
const exported = (exportedBy: string, exportedAt = new Date().toISOString()): Partial<TransferOrderView> => ({
  status: 'EXPORTED',
  exports: [{ id: 'x1', exportNo: 1, rowCount: 1, total: '3000000', fileSha256: 'a', exportedAt, exportedBy }],
});

describe('màn hình lệnh chuyển tiền', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    vi.restoreAllMocks();
  });

  describe('lập', () => {
    const open = async (found: readonly TransferCandidateView[]) => {
      screen = financeScreen(ACCOUNTANT);
      await screen.open('/finance/transfer-orders/new');
      await answerAccounts(screen);
      // Chỉ có một tài khoản ngân hàng nên tự chọn.
      const asked = screen.request('GET', '/api/transfer-orders/candidates');
      expect(asked.request.params.get('cashAccountId')).toBe(BANK);
      await screen.reply(asked, found);
    };
    const tick = async (label: string) => {
      screen.root().querySelector<HTMLInputElement>(`input[aria-label="${label}"]`)?.click();
      await screen.settle();
    };

    it('chọn hết phiếu của đối tác, cộng tổng và gửi theo thứ tự đang hiện; lỗi của lõi vào đúng phiếu', async () => {
      await open([
        candidate(),
        candidate({ paymentId: 'pc2', docNo: 'PC-2026-000002', amount: '2000000' }),
        candidate({ paymentId: 'pc3', docNo: 'PC-2026-000003', kind: 'SALARY', payeeName: 'Bảng lương', amount: '9' }),
      ]);
      await screen.click('Lập lệnh');
      expect(screen.text()).toContain('Chọn ít nhất một phiếu chi.');
      await tick('Chọn mọi phiếu trả nhà cung cấp, khách hàng');
      expect(screen.text('[data-testid="picked"]')).toBe('Đã chọn 2 phiếu, tổng 3.000.000 đồng.');
      await screen.click('Lập lệnh');
      const sent = screen.request('POST', '/api/transfer-orders');
      expect(sent.request.body).toMatchObject({ cashAccountId: BANK, paymentIds: ['pc1', 'pc2'] });
      await screen.problem(sent, 422, 'MEP-FIN-TRANSFER-ORDER-INVALID', [
        { field: 'paymentIds[1]', message: 'Phiếu PC-2026-000002 cùng số tài khoản nhận với phiếu PC-2026-000001.' },
      ]);
      expect(screen.text('tbody .mep-form-error')).toContain('PC-2026-000002 cùng số tài khoản nhận');
    });

    it('phiếu lương phải đứng riêng', async () => {
      await open([candidate(), candidate({ paymentId: 'pc3', docNo: 'PC-2026-000003', kind: 'SALARY' })]);
      await tick('Chọn phiếu PC-2026-000001');
      await tick('Chọn phiếu PC-2026-000003');
      await screen.click('Lập lệnh');
      expect(screen.text()).toContain('phải đứng riêng');
      expect(screen.pending('/api/transfer-orders')).toHaveLength(0);
      await tick('Chọn phiếu PC-2026-000001');
      await screen.click('Lập lệnh');
      expect(screen.request('POST', '/api/transfer-orders').request.body).toMatchObject({ paymentIds: ['pc3'] });
    });

    it('không còn phiếu nào thì nói vì sao', async () => {
      await open([]);
      expect(screen.text('[data-testid="no-candidates"]')).toContain('không còn phiếu chi nào chờ chuyển');
    });
  });

  describe('chi tiết', () => {
    const open = async (shown: TransferOrderView, permissions: readonly string[] = ACCOUNTANT) => {
      screen = financeScreen(permissions);
      await screen.open(`/finance/transfer-orders/${ID}`);
      await answerAccounts(screen);
      await screen.reply(screen.request('GET', URL), shown, 4);
    };

    it('xuất tệp: ghi nhận bằng ETag, rồi tải tệp; tài khoản nhận đã đổi thì nhắc', async () => {
      const made: string[] = [];
      vi.stubGlobal(
        'URL',
        Object.assign(globalThis.URL, { createObjectURL: () => 'blob:x', revokeObjectURL: () => 0 }),
      );
      vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
        made.push(this.download);
      });
      await open(order());
      expect(linkTo(screen, 'PC-2026-000001')).toBe('/finance/payments/pc1');
      await screen.click('Xuất tệp');
      const sent = screen.request('POST', `${URL}/exports`);
      expect(sent.request.headers.get('If-Match')).toBe('"4"');
      await screen.reply(
        sent,
        { id: 'x1', exportNo: 1, rowCount: 1, total: '3000000', changedAccounts: ['PC-2026-000001'] },
        1,
        201,
      );
      const [file] = screen.pending(`${URL}/exports/x1/file`);
      file?.flush(new ArrayBuffer(2), {
        headers: { 'Content-Disposition': 'attachment; filename="LCT-2026-000001-1.xlsx"' },
      });
      await screen.settle();
      expect(made).toEqual(['LCT-2026-000001-1.xlsx']);
      expect(screen.text('[data-testid="changed-accounts"]')).toContain('PC-2026-000001 đã đổi');
      vi.unstubAllGlobals();
    });

    it('người đã duyệt phiếu trong lệnh: không có nút Xuất mà có lý do', async () => {
      await open(order({ exportBlockedReason: 'Bạn đã duyệt phiếu PC-2026-000001 nên người khác phải xuất tệp.' }));
      expect(screen.buttons()).not.toContain('Xuất tệp');
      expect(screen.text('[data-testid="transfer-blocked"]')).toContain(
        'Bạn chưa xuất tệp được: Bạn đã duyệt phiếu PC-2026-000001',
      );
      expect(screen.buttons()).toContain('Hủy lệnh');
    });

    it('đã xuất: người xuất tải lại được trong 15 phút, và xuất lần nữa thì cảnh báo trả tiền hai lần', async () => {
      await open(order(exported(ME)));
      expect(screen.buttons()).toContain('Tải tệp');
      expect(screen.buttons()).not.toContain('Hủy lệnh');
      screen.notifier.answer = null;
      await screen.click('Xuất lại tệp');
      expect(screen.notifier.questions[0]?.message).toContain('trả tiền hai lần');
      expect(screen.pending(`${URL}/exports`)).toHaveLength(0);
    });

    it('quá 15 phút thì không còn nút tải tệp', async () => {
      await open(order(exported(ME, new Date(Date.now() - 16 * 60_000).toISOString())));
      expect(screen.buttons()).not.toContain('Tải tệp');
    });

    it('kế toán trưởng ghi phiếu ngân hàng chưa trả, và hủy lệnh đã xuất phải có lý do', async () => {
      await open(order(exported('nguoi-xuat')), CHIEF);
      screen.notifier.answer = { comment: 'Ngân hàng báo sai tên chủ tài khoản' };
      await screen.click('Ghi là chưa trả');
      const failed = screen.request('POST', `${URL}/lines/d1/fail`);
      expect(failed.request.body).toEqual({ reason: 'Ngân hàng báo sai tên chủ tài khoản' });
      expect(failed.request.headers.get('If-Match')).toBe('"4"');
      await screen.reply(failed, order(exported('nguoi-xuat')), 5);
      await screen.click('Hủy lệnh');
      expect(screen.notifier.questions[1]?.comment).toMatchObject({ required: true });
      expect(screen.request('POST', `${URL}/cancel`).request.headers.get('If-Match')).toBe('"5"');
    });
  });

  it('danh sách lọc theo tình trạng và nêu tài khoản chi', async () => {
    screen = financeScreen(ACCOUNTANT);
    await screen.open('/finance/transfer-orders?status=OPEN');
    const asked = screen.request('GET', '/api/transfer-orders');
    expect(asked.request.params.get('status')).toBe('OPEN');
    const { lines, ...head } = order();
    await screen.reply(asked, pageOf([{ ...head, paymentCount: lines.length }]));
    await answerAccounts(screen);
    expect(linkTo(screen, 'LCT-2026-000001')).toBe(`/finance/transfer-orders/${ID}`);
    expect(screen.text('tbody')).toContain('VCB · Vietcombank');
    expect(screen.text('tbody')).toContain('Chưa xuất tệp');
  });
});
