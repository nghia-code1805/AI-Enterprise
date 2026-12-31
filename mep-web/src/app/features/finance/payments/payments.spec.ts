import type { PaymentView, SalaryPayable } from '@api/generated';
import { approval } from '@core/testing/documents';
import { pageOf, select } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { answerAccounts, BANK, CASH, financeScreen } from '../common/finance-screen';

const ID = '01900000-0000-7000-8000-0000000000d1';
const SUPPLIER = '01900000-0000-7000-8000-0000000000a1';
const INVOICE = '01900000-0000-7000-8000-0000000000b1';
const URL = `/api/payments/${ID}`;
const CLERK = [
  'finance.payment:read',
  'finance.payment:create',
  'finance.cash-account:read',
  'masterdata.supplier-bank-account:read',
  'masterdata.customer-bank-account:read',
];

const debt = (settleDocType = 'SUPPLIER_INVOICE') => ({
  settleDocType,
  settleDocId: INVOICE,
  sourceDocType: settleDocType,
  sourceDocId: INVOICE,
  docNo: 'HDMV-2026-000001',
  docDate: '2026-12-01',
  dueDate: '2027-01-15',
  openAmount: '3000000',
  heldAmount: '0',
  availableAmount: '3000000',
});
const bankAccount = (id: string, detailsChangedAt: string, status = 'ACTIVE') => ({
  id,
  supplierId: SUPPLIER,
  bankName: 'BIDV',
  accountNo: `00${id}`,
  accountHolder: 'CTY THEP',
  detailsChangedAt,
  status,
});
const payable = (extra: Partial<SalaryPayable> = {}): SalaryPayable => ({
  id: 'dot-1',
  kind: 'SALARY',
  method: 'BANK',
  orgUnitId: 'pn',
  headcount: 12,
  total: '90000000',
  reference: 'bảng lương BL-2026-000001, đợt 1',
  payDate: '2027-01-05',
  changedAccounts: 0,
  paid: false,
  partlyPaid: false,
  paymentId: null,
  ...extra,
});
const payment = (extra: Partial<PaymentView> = {}): PaymentView => ({
  id: ID,
  docNo: null,
  docDate: '2026-12-31',
  orgUnitId: 'cn-a',
  status: 'PENDING_APPROVAL',
  kind: 'SUPPLIER',
  cashAccountId: BANK,
  supplierId: SUPPLIER,
  customerId: null,
  supplierBankAccountId: 'tk1',
  customerBankAccountId: null,
  payeeName: 'Công ty Thép',
  payeeBankName: 'BIDV',
  payeeAccountNoMasked: '••••0001',
  payeeAccountHolder: 'CTY THEP',
  payeeChangedAt: null,
  extraApprovalLevels: 0,
  amount: '3000000',
  description: 'Trả tiền thép',
  payableId: null,
  lateReason: null,
  contribution: null,
  taxLines: [],
  reversalOfId: null,
  reversedById: null,
  unallocatedAmount: '0',
  warnings: [],
  lines: [{ lineNo: 1, settleDocType: 'SUPPLIER_INVOICE', settleDocId: INVOICE, amount: '3000000', openItem: null }],
  version: 1,
  ...extra,
});

describe('màn hình phiếu chi', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    vi.restoreAllMocks();
  });

  const openNew = async (query: string, permissions: readonly string[] = CLERK) => {
    screen = financeScreen(permissions);
    await screen.open(`/finance/payments/new?${query}`);
    await answerAccounts(screen, [
      { cashAccountId: CASH, balance: '1000000', sharedWith: [] },
      { cashAccountId: BANK, balance: '500000000', sharedWith: ['TCB'] },
    ]);
  };
  const setField = async (label: string, value: string) => screen.type(screen.field(label), value);
  const options = (label: string) =>
    Array.from(screen.field(label).querySelectorAll('option')).map((option) => option.textContent.trim());

  it('trả nhà cung cấp bằng chuyển khoản: chọn tài khoản nhận, tài khoản mới đổi thì báo thêm người duyệt', async () => {
    await openNew(`supplierId=${SUPPLIER}&settleDocId=${INVOICE}`);
    await screen.reply(screen.request('GET', '/api/payments/open-debts'), [debt()]);
    expect(screen.field('Số tiền chi').value).toBe('3.000.000');
    await select(screen, 'Quỹ', BANK);
    await screen.reply(
      screen.request('GET', `/api/suppliers/${SUPPLIER}/bank-accounts`),
      pageOf([
        bankAccount('tk1', new Date().toISOString()),
        bankAccount('tk2', '2026-01-01T00:00:00Z'),
        bankAccount('tk3', '2026-01-01T00:00:00Z', 'INACTIVE'),
      ]),
    );
    expect(options('Tài khoản nhận')).toHaveLength(3);
    await select(screen, 'Tài khoản nhận', 'tk1');
    expect(screen.text('[data-testid="payee-recent"]')).toContain('thêm một người duyệt');
    await select(screen, 'Tài khoản nhận', 'tk2');
    expect(screen.root().querySelector('[data-testid="payee-recent"]')).toBeNull();
    expect(screen.text('[data-testid="cash-balance"]')).toContain('số dư chung với quỹ TCB');
    await setField('Người nhận tiền', 'Công ty Thép');
    await setField('Diễn giải', 'Trả tiền thép');
    await screen.click('Lưu nháp');
    expect(screen.request('POST', '/api/payments').request.body).toEqual({
      kind: 'SUPPLIER',
      cashAccountId: BANK,
      orgUnitId: 'cn-a',
      docDate: expect.any(String) as string,
      supplierId: SUPPLIER,
      customerId: null,
      supplierBankAccountId: 'tk2',
      customerBankAccountId: null,
      payeeName: 'Công ty Thép',
      amount: '3000000',
      description: 'Trả tiền thép',
      lines: [{ settleDocType: 'SUPPLIER_INVOICE', settleDocId: INVOICE, amount: '3000000' }],
      payableId: null,
      lateReason: null,
      contribution: null,
      taxLines: null,
    });
  });

  it('chi tiền mặt quá số dư: chỉ nhắc, vẫn lưu được và không có tài khoản nhận', async () => {
    await openNew(`supplierId=${SUPPLIER}&settleDocId=${INVOICE}`);
    await screen.reply(screen.request('GET', '/api/payments/open-debts'), [debt()]);
    await select(screen, 'Quỹ', CASH);
    expect(screen.text('[data-testid="cash-balance"]')).toContain('Quỹ chỉ còn 1.000.000 đồng');
    await setField('Người nhận tiền', 'A');
    await setField('Diễn giải', 'Trả');
    await screen.click('Lưu nháp');
    expect(screen.request('POST', '/api/payments').request.body).toMatchObject({ supplierBankAccountId: null });
  });

  it('trả lại khách hàng: phải chọn khoản và số tiền bằng đúng tổng', async () => {
    await openNew(`kind=CUSTOMER_REFUND&customerId=${SUPPLIER}`);
    await screen.reply(screen.request('GET', '/api/payments/customer-credits'), [debt('RECEIPT')]);
    await select(screen, 'Quỹ', CASH);
    await setField('Người nhận tiền', 'A');
    await setField('Diễn giải', 'Trả lại');
    await setField('Số tiền chi', '4000000');
    await screen.click('Lưu nháp');
    expect(screen.text()).toContain('Chọn ít nhất một khoản.');
    screen.root().querySelector<HTMLInputElement>('td input[type="checkbox"]')?.click();
    await screen.settle();
    expect(screen.text()).toContain('phải bằng đúng tổng các khoản đã chọn');
    await screen.click('Lưu nháp');
    expect(screen.pending('/api/payments')).toEqual([]);
    await setField('Số tiền chi', '3000000');
    await screen.click('Lưu nháp');
    expect(screen.request('POST', '/api/payments').request.body).toMatchObject({
      customerId: SUPPLIER,
      lines: [{ settleDocType: 'RECEIPT' }],
    });
  });

  it('chi lương: loại quỹ theo đợt, ngày ngoài tháng trả thì nhắc, chi muộn phần còn lại cần lý do', async () => {
    await openNew('kind=SALARY');
    await screen.reply(screen.request('GET', '/api/payments/payables'), [
      payable(),
      payable({ id: 'dot-2', partlyPaid: true, payDate: '2026-11-05', total: '5000000', changedAccounts: 2 }),
      payable({ id: 'dot-3', paymentId: 'phieu-khac' }),
      payable({ id: 'tu-1', kind: 'SALARY_ADVANCE' }),
    ]);
    expect(options('Đợt chi lương')).toHaveLength(3);
    await setField('Ngày chứng từ', '31/12/2026');
    await select(screen, 'Đợt chi lương', 'dot-1');
    expect(options('Quỹ')).toEqual(['Chọn…', 'VCB · Vietcombank']);
    expect(screen.text('[data-testid="payable-month"]')).toContain('01/2027');
    await select(screen, 'Đợt chi lương', 'dot-2');
    expect(screen.text('[data-testid="payable-changed"]')).toContain('2 người');
    await select(screen, 'Quỹ', BANK);
    await screen.click('Lưu nháp');
    expect(screen.pending('/api/payments')).toEqual([]);
    await setField('Lý do chi muộn', 'Ngân hàng trả lại lần trước');
    await screen.click('Lưu nháp');
    expect(screen.request('POST', '/api/payments').request.body).toMatchObject({
      kind: 'SALARY',
      payableId: 'dot-2',
      amount: '5000000',
      lateReason: 'Ngân hàng trả lại lần trước',
      supplierId: null,
      lines: [],
    });
  });

  it('nộp bảo hiểm: điền sẵn số còn phải nộp của pháp nhân, không cho nộp quá', async () => {
    await openNew('kind=INSURANCE');
    await select(screen, 'Quỹ', BANK);
    const asked = screen.request('GET', '/api/payments/contributions-due');
    expect(asked.request.params.get('orgUnitId')).toBe('cn-a');
    await screen.reply(asked, {
      socialInsurance: '2550000',
      healthInsurance: '450000',
      unemploymentInsurance: '200000',
      unionFee: '200000',
      incomeTax: '999',
    });
    expect(screen.field('Bảo hiểm xã hội').value).toBe('2.550.000');
    await setField('Diễn giải', 'Nộp bảo hiểm');
    await setField('Bảo hiểm y tế', '450001');
    await screen.click('Lưu nháp');
    expect(screen.pending('/api/payments')).toEqual([]);
    await setField('Bảo hiểm y tế', '450000');
    await screen.click('Lưu nháp');
    expect(screen.request('POST', '/api/payments').request.body).toMatchObject({
      kind: 'INSURANCE',
      amount: '3400000',
      payeeName: 'Cơ quan bảo hiểm xã hội',
      contribution: { socialInsurance: '2550000', healthInsurance: '450000', unionFee: '200000', incomeTax: '0' },
    });
  });

  it('nộp thuế: lấy số còn phải nộp thành dòng, nói phần phiếu khác giữ và thuế đầu vào chưa khấu trừ', async () => {
    await openNew('kind=TAX');
    await setField('Kỳ thuế', '2026-Q4');
    await screen.click('Lấy số còn phải nộp');
    await screen.reply(screen.request('GET', '/api/payments/tax-dues'), {
      period: '2026-Q4',
      asOf: '2026-12-31',
      undeductedVat: '700000',
      dues: [
        {
          taxType: 'VAT',
          accountCode: '33311',
          dueAmount: '5000000',
          heldAmount: '1000000',
          availableAmount: '4000000',
        },
        { taxType: 'FEE', accountCode: '3339', dueAmount: '0', heldAmount: '0', availableAmount: '0' },
      ],
    });
    const notes = Array.from(screen.root().querySelectorAll('[data-testid="tax-note"]')).map((n) => n.textContent);
    expect(notes).toHaveLength(3);
    expect(notes.join(' ')).toContain('đang giữ 1.000.000');
    expect(notes.join(' ')).toContain('700.000');
    await select(screen, 'Quỹ', BANK);
    await setField('Diễn giải', 'Nộp thuế quý 4');
    await screen.click('Lưu nháp');
    expect(screen.request('POST', '/api/payments').request.body).toMatchObject({
      kind: 'TAX',
      amount: '4000000',
      taxLines: [{ taxType: 'VAT', period: '2026-Q4', accountCode: '33311', amount: '4000000' }],
    });
  });

  it('không có quyền toàn doanh nghiệp thì nói rõ và vẫn nhập tay được', async () => {
    await openNew('kind=TAX');
    await screen.click('Lấy số còn phải nộp');
    await screen.problem(screen.request('GET', '/api/payments/tax-dues'), 403, 'MEP-API-FORBIDDEN');
    expect(screen.text('[data-testid="tax-note"]')).toContain('toàn doanh nghiệp');
  });

  describe('chi tiết', () => {
    const openPage = async (view: PaymentView, permissions: readonly string[] = CLERK) => {
      screen = financeScreen(permissions);
      await screen.open(`/finance/payments/${ID}`);
      await screen.reply(screen.request('GET', URL), view);
      await answerAccounts(screen, [{ cashAccountId: BANK, balance: '1000000', sharedWith: [] }]);
      for (const target of screen.pending(`${URL}/history`)) {
        await screen.reply(target, []);
      }
      for (const target of screen.pending(`/api/documents/PAYMENT/${ID}/approval`)) {
        await screen.reply(target, approval({ status: view.status, canApprove: true, canReturn: true }));
      }
      await screen.nameLabels();
    };

    it('người duyệt thấy tài khoản mới đổi, số dư không đủ và số tài khoản che', async () => {
      await openPage(payment({ extraApprovalLevels: 1, payeeChangedAt: '2026-12-30T01:00:00Z' }));
      expect(screen.text('[data-testid="payment-extra-level"]')).toContain('Gọi hỏi lại bên nhận');
      expect(screen.text('[data-testid="cash-balance"]')).toContain('Quỹ chỉ còn 1.000.000');
      expect(screen.text('.mep-facts')).toContain('BIDV, ••••0001, CTY THEP');
      await screen.click('Duyệt');
      expect(screen.notifier.questions[0]?.message).toContain('Đối chiếu người nhận');
    });

    it('phiếu chi lương nêu đợt chi, không có tên người', async () => {
      await openPage(payment({ kind: 'SALARY', payableId: 'dot-1', supplierId: null, lines: [] }));
      await screen.reply(screen.request('GET', `${URL}/payable`), payable({ changedAccounts: 1 }));
      expect(screen.text('.mep-facts')).toContain('đợt 1, 12 người');
      expect(screen.text('[data-testid="payable-changed"]')).toContain('1 người');
    });

    it('phiếu nộp bảo hiểm và thuế liệt kê từng khoản, bỏ khoản bằng 0', async () => {
      await openPage(
        payment({
          kind: 'INSURANCE',
          supplierId: null,
          lines: [],
          contribution: {
            month: '2026-11-01',
            amounts: {
              socialInsurance: '2550000',
              healthInsurance: '450000',
              unemploymentInsurance: '0',
              unionFee: '0',
              incomeTax: '0',
            },
          },
        }),
      );
      expect(screen.text()).toContain('Nộp cho tháng lương 11/2026');
      expect(screen.text('.mep-totals')).not.toContain('Kinh phí công đoàn');
    });
  });
});
