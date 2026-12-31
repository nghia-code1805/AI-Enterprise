import type { OpenDebtView, ReceiptView } from '@api/generated';
import { approval, linkTo } from '@core/testing/documents';
import { pageOf, pick, select } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { answerAccounts, BANK, CASH, financeScreen } from '../common/finance-screen';

const ID = '01900000-0000-7000-8000-0000000000d1';
const CUSTOMER = '01900000-0000-7000-8000-0000000000a1';
const INVOICE = '01900000-0000-7000-8000-0000000000b1';
const URL = `/api/receipts/${ID}`;
const ACCOUNTANT = ['finance.receipt:read', 'finance.bank-receipt:create', 'finance.cash-account:read'];
const CASHIER = ['finance.receipt:read', 'finance.receipt:create', 'finance.cash-account:read'];

const debt = (extra: Partial<OpenDebtView> = {}): OpenDebtView => ({
  settleDocType: 'SALES_INVOICE',
  settleDocId: INVOICE,
  sourceDocType: 'SALES_INVOICE',
  sourceDocId: INVOICE,
  docNo: 'HDB-2026-000001',
  docDate: '2026-12-01',
  dueDate: '2026-12-15',
  openAmount: '3000000',
  heldAmount: '0',
  availableAmount: '3000000',
  ...extra,
});
const OLD = debt({
  settleDocType: 'OPEN_ITEM',
  settleDocId: 'k2',
  sourceDocType: 'OPENING_BALANCE',
  sourceDocId: 'sddk',
  docNo: 'HD-0125',
  openAmount: '2000000',
  heldAmount: '500000',
  availableAmount: '1500000',
});

const receipt = (extra: Partial<ReceiptView> = {}): ReceiptView => ({
  id: ID,
  docNo: null,
  docDate: '2026-12-31',
  orgUnitId: 'cn-a',
  status: 'DRAFT',
  kind: 'CUSTOMER',
  cashAccountId: BANK,
  customerId: CUSTOMER,
  supplierId: null,
  payerName: 'Công ty A',
  amount: '4000000',
  description: 'Thu tiền hàng',
  bankRef: 'FT01',
  reversalOfId: null,
  reversedById: null,
  unallocatedAmount: '500000',
  warnings: [],
  lines: [
    { lineNo: 1, settleDocType: 'SALES_INVOICE', settleDocId: INVOICE, amount: '2000000', openItem: null },
    {
      lineNo: 2,
      settleDocType: 'OPEN_ITEM',
      settleDocId: 'k2',
      amount: '1500000',
      openItem: {
        sourceDocType: 'OPENING_BALANCE',
        sourceDocId: 'sddk',
        docNo: 'HD-0125',
        docDate: '2026-06-30',
        dueDate: null,
      },
    },
  ],
  salaryLines: [],
  version: 1,
  ...extra,
});

describe('màn hình phiếu thu', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    vi.restoreAllMocks();
  });

  const checks = () => Array.from(screen.root().querySelectorAll<HTMLInputElement>('td input[type="checkbox"]'));
  const tick = async (row: number) => {
    checks()[row]?.click();
    await screen.settle();
  };

  describe('lập mới', () => {
    const openNew = async (permissions: readonly string[], query = '') => {
      screen = financeScreen(permissions);
      await screen.open(`/finance/receipts/new${query}`);
      await answerAccounts(screen);
    };

    it('tích khoản nợ thì số tiền tự bằng tổng; gửi đơn vị của quỹ và khoản đầu kỳ đúng dạng', async () => {
      await openNew(CASHIER);
      await pick(screen, 'Khách hàng', '/api/customers', [{ id: CUSTOMER, code: 'KH', name: 'Công ty A' }]);
      const asked = screen.request('GET', '/api/receipts/open-debts');
      expect(asked.request.params.get('customerId')).toBe(CUSTOMER);
      await screen.reply(asked, [debt(), OLD]);
      await screen.nameLabels();
      expect(screen.text()).toContain('Hóa đơn bán HDB-2026-000001');
      expect(screen.text()).toContain('Số dư đầu kỳ HD-0125');
      expect(screen.text()).toContain('Phiếu khác đang giữ 500.000');
      await tick(0);
      await tick(1);
      expect(screen.field('Số tiền thu').value).toBe('4.500.000');
      await select(screen, 'Quỹ', CASH);
      await screen.type(screen.field('Người nộp tiền'), 'Công ty A');
      await screen.type(screen.field('Diễn giải'), 'Thu tiền hàng');
      await screen.click('Lưu nháp');
      expect(screen.request('POST', '/api/receipts').request.body).toMatchObject({
        kind: 'CUSTOMER',
        cashAccountId: CASH,
        orgUnitId: 'cn-a',
        customerId: CUSTOMER,
        supplierId: null,
        amount: '4500000',
        bankRef: null,
        lines: [
          { settleDocType: 'SALES_INVOICE', settleDocId: INVOICE, amount: '3000000' },
          { settleDocType: 'OPEN_ITEM', settleDocId: 'k2', amount: '1500000' },
        ],
      });
    });

    it('mở từ một giao dịch trên sao kê: có sẵn quỹ, ngày, số tiền, số tham chiếu', async () => {
      await openNew(
        ACCOUNTANT,
        `?cashAccountId=${BANK}&docDate=2026-12-05&amount=3400000&bankRef=FT01&description=CK%20tien%20hang&customerId=${CUSTOMER}`,
      );
      await screen.reply(screen.request('GET', '/api/receipts/open-debts'), [debt(), OLD]);
      await screen.nameLabels();
      expect(screen.field('Ngày chứng từ').value).toBe('05/12/2026');
      expect(screen.field('Số tiền thu').value).toBe('3.400.000');
      expect(screen.field('Số tham chiếu của ngân hàng').value).toBe('FT01');
      expect(screen.field('Diễn giải').value).toBe('CK tien hang');
      await tick(0);
      await tick(1);
      expect(screen.field('Số tiền thu').value).toBe('3.400.000');
      await screen.click('Lưu nháp');
      expect(screen.request('POST', '/api/receipts').request.body).toMatchObject({
        cashAccountId: BANK,
        docDate: '2026-12-05',
        amount: '3400000',
        bankRef: 'FT01',
        lines: [{ amount: '3000000' }, { amount: '400000' }],
      });
    });

    it('giá trị lạ trên địa chỉ thì bỏ', async () => {
      await openNew(ACCOUNTANT, '?cashAccountId=x&docDate=2026-13-40&amount=abc');
      expect(screen.field('Số tiền thu').value).toBe('');
      expect(screen.field('Ngày chứng từ').value).not.toBe('');
    });

    it('gõ số tiền trước thì chỉ điền phần còn lại; phần thừa là tiền trả trước', async () => {
      await openNew(CASHIER, `?customerId=${CUSTOMER}`);
      await screen.type(screen.field('Số tiền thu'), '3400000');
      await screen.reply(screen.request('GET', '/api/receipts/open-debts'), [debt(), OLD]);
      await tick(0);
      expect(screen.text('[data-testid="debts-extra"]')).toContain('400.000 đồng là tiền khách trả trước');
      await tick(1);
      expect(screen.field('Số tiền thu').value).toBe('3400000');
      expect(screen.root().querySelector('[data-testid="debts-extra"]')).toBeNull();
    });

    it('các khoản vượt số tiền thì báo và không gửi', async () => {
      await openNew(CASHIER, `?customerId=${CUSTOMER}&settleDocId=${INVOICE}`);
      await screen.reply(screen.request('GET', '/api/receipts/open-debts'), [debt()]);
      expect(checks()[0]?.checked).toBe(true);
      await select(screen, 'Quỹ', CASH);
      await screen.type(screen.field('Người nộp tiền'), 'A');
      await screen.type(screen.field('Diễn giải'), 'Thu');
      await screen.type(screen.field('Số tiền thu'), '1000000');
      expect(screen.text('[data-testid="debts-over"]')).toContain('2.000.000 đồng');
      await screen.click('Lưu nháp');
      expect(screen.pending('/api/receipts')).toEqual([]);
    });

    it('khoản phiếu khác giữ hết thì không tích được', async () => {
      await openNew(CASHIER, `?customerId=${CUSTOMER}`);
      await screen.reply(screen.request('GET', '/api/receipts/open-debts'), [
        debt({ heldAmount: '3000000', availableAmount: '0' }),
      ]);
      expect(checks()[0]?.disabled).toBe(true);
    });

    it('kế toán viên chỉ thấy tài khoản ngân hàng, và có ô số tham chiếu', async () => {
      await openNew(ACCOUNTANT);
      const options = Array.from(screen.field('Quỹ').querySelectorAll('option')).map((o) => o.textContent.trim());
      expect(options).toEqual(['Chọn…', 'VCB · Vietcombank']);
      await select(screen, 'Quỹ', BANK);
      expect(screen.field('Số tham chiếu của ngân hàng')).not.toBeNull();
    });

    it('lỗi lõi trả về theo dòng đã gửi thì hiện ở đúng khoản', async () => {
      await openNew(CASHIER, `?customerId=${CUSTOMER}`);
      await screen.reply(screen.request('GET', '/api/receipts/open-debts'), [debt(), OLD]);
      await tick(1);
      await select(screen, 'Quỹ', CASH);
      await screen.type(screen.field('Người nộp tiền'), 'A');
      await screen.type(screen.field('Diễn giải'), 'Thu');
      await screen.click('Lưu nháp');
      await screen.problem(screen.request('POST', '/api/receipts'), 409, 'MEP-FIN-EXCEEDS-OPEN-AMOUNT', [
        { field: 'lines[0].amount', message: 'Chỉ còn 1.000.000' },
      ]);
      const rows = Array.from(screen.root().querySelectorAll('mep-line-grid tbody tr'));
      expect(rows.findIndex((row) => row.textContent.includes('Chỉ còn 1.000.000'))).toBeGreaterThanOrEqual(1);
    });

    it('lương bị trả lại: tổng các khoản đã tích là số tiền, không hỏi khách hàng', async () => {
      await openNew(ACCOUNTANT, '?kind=SALARY_RETURN');
      await screen.reply(screen.request('GET', '/api/receipts/salary-returns'), [
        salaryReturn('d1', '7000000'),
        salaryReturn('d2', '5000000'),
      ]);
      await tick(0);
      await tick(1);
      await select(screen, 'Quỹ', BANK);
      await screen.type(screen.field('Bên trả lại'), 'Vietcombank');
      await screen.click('Lưu nháp');
      expect(screen.request('POST', '/api/receipts').request.body).toMatchObject({
        kind: 'SALARY_RETURN',
        amount: '12000000',
        customerId: null,
        lines: [],
        salaryReturnIds: ['d1', 'd2'],
      });
    });
  });

  describe('chi tiết', () => {
    const openPage = async (permissions: readonly string[], view: ReceiptView) => {
      screen = financeScreen(permissions);
      await screen.open(`/finance/receipts/${ID}`);
      await screen.reply(screen.request('GET', URL), view);
      await answerAccounts(screen);
      for (const target of screen.pending(`${URL}/history`)) {
        await screen.reply(target, []);
      }
      for (const target of screen.pending(`/api/documents/RECEIPT/${ID}/approval`)) {
        await screen.reply(target, approval({ status: view.status }));
      }
      await screen.nameLabels();
    };

    it('nói rõ từng khoản được đóng, kể cả hóa đơn đầu kỳ, và phần trả trước', async () => {
      await openPage(ACCOUNTANT, receipt());
      expect(screen.text('mep-settled-lines')).toContain('Số dư đầu kỳ HD-0125');
      expect(screen.text('[data-testid="receipt-prepaid"]')).toContain('500.000 đồng là tiền khách trả trước');
      expect(screen.buttons()).not.toContain('Tải bản in');
    });

    it('phiếu tiền mặt có bản in; kế toán viên không sửa được phiếu của thủ quỹ', async () => {
      await openPage(ACCOUNTANT, receipt({ cashAccountId: CASH, bankRef: null }));
      expect(screen.buttons()).toContain('Tải bản in');
      expect(screen.buttons()).not.toContain('Sửa');
    });

    it('sửa bản nháp: khoản đã lưu được tích sẵn với số cũ', async () => {
      await openPage(ACCOUNTANT, receipt());
      await screen.click('Sửa');
      await screen.reply(screen.request('GET', '/api/receipts/open-debts'), [debt(), OLD]);
      expect(checks().map(({ checked }) => checked)).toEqual([true, true]);
      expect(screen.field('Số tiền thu').value).toBe('4.000.000');
      expect(screen.text('[data-testid="debts-extra"]')).toContain('500.000');
      await screen.click('Lưu nháp');
      expect(screen.request('PUT', URL).request.body).toMatchObject({
        amount: '4000000',
        lines: [{ amount: '2000000' }, { amount: '1500000' }],
      });
    });

    it('đã ghi sổ thì lập được phiếu đảo, hỏi lý do', async () => {
      await openPage(ACCOUNTANT, receipt({ status: 'POSTED', docNo: 'PT-2026-000001' }));
      screen.notifier.answer = { comment: 'Nhập nhầm khách hàng' };
      await screen.click('Lập phiếu đảo');
      expect(screen.request('POST', `${URL}/reverse`).request.body).toEqual({
        docDate: null,
        reason: 'Nhập nhầm khách hàng',
      });
    });
  });

  it('danh sách có tên quỹ và nút lập phiếu', async () => {
    screen = financeScreen(ACCOUNTANT);
    await screen.open('/finance/receipts');
    await answerAccounts(screen);
    await screen.reply(screen.request('GET', '/api/receipts'), pageOf([receipt({ docNo: 'PT-2026-000001' })]));
    expect(screen.text('mep-document-list')).toContain('VCB · Vietcombank');
    expect(screen.text('mep-document-list')).toContain('PT-2026-000001');
    expect(linkTo(screen, 'Lập phiếu thu')).toBe('/finance/receipts/new');
  });
});

const salaryReturn = (payoutLineId: string, amount: string) => ({
  payoutLineId,
  payrollNo: 'BL-2026-000001',
  accountSuffix: '6789',
  orgUnitId: 'cn-a',
  returnedOn: '2026-12-30',
  amount,
  receiptId: null,
});
