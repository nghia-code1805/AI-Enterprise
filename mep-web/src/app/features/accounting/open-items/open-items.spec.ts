import type { DebtAmountsView } from '@api/generated';
import { linkTo } from '@core/testing/documents';
import { pageOf } from '@core/testing/forms';
import type { Screen } from '@core/testing/screen';
import { accountingScreen, openItem } from '../common/accounting-screen';

const CUSTOMER = '01900000-0000-7000-8000-0000000000a1';
const CLEARING = '01900000-0000-7000-8000-0000000000c1';
const READER = ['accounting.open-item:read'];
const CLERK = [...READER, 'accounting.open-item:update'];

const amounts = (extra: Partial<DebtAmountsView> = {}): DebtAmountsView => ({
  total: '5000000',
  notDue: '2000000',
  overdue: '3000000',
  overdue1To30: '3000000',
  overdue31To60: '0',
  overdue61To90: '0',
  overdueOver90: '0',
  noDueDate: '0',
  prepaid: '400000',
  ...extra,
});
const clearing = (extra: object = {}) => ({
  id: CLEARING,
  kind: 'MANUAL',
  status: 'ACTIVE',
  accountCode: '131',
  partnerType: 'CUSTOMER',
  partnerId: CUSTOMER,
  amount: '1000000',
  note: null,
  journalEntryId: null,
  createdAt: '2026-12-31T01:00:00Z',
  createdBy: 'u1',
  cancelledAt: null,
  cancelledBy: null,
  cancelReason: null,
  version: 3,
  ...extra,
});
const clearingLines = [
  {
    openItemId: 'k1',
    amount: '1000000',
    openItem: {
      sourceDocType: 'SALES_INVOICE',
      sourceDocId: 'hd-1',
      docNo: 'HDB-2026-000001',
      docDate: '2026-12-01',
      dueDate: null,
      side: 'DEBIT',
    },
  },
];

describe('màn hình công nợ', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  const checks = () => Array.from(screen.root().querySelectorAll<HTMLInputElement>('td input[type="checkbox"]'));
  const tick = async (index: number) => {
    checks()[index]?.click();
    await screen.settle();
  };

  it('theo đối tác: xếp nợ quá hạn trước, tiền trả trước ở cột riêng, mở ra các khoản của đối tác', async () => {
    screen = accountingScreen(READER);
    await screen.open('/accounting/open-items');
    const asked = screen.request('GET', '/api/open-items/by-partner');
    expect(asked.request.params.get('partnerType')).toBe('CUSTOMER');
    expect(asked.request.params.get('sort')).toBe('overdue,desc');
    await screen.reply(asked, {
      asOf: '2026-12-31',
      totals: amounts(),
      partners: pageOf([{ partnerId: CUSTOMER, amounts: amounts() }]),
    });
    await screen.nameLabels();
    expect(screen.text('[data-testid="debt-totals"]')).toContain('Trong đó quá hạn3.000.000');
    expect(screen.text('[data-testid="debt-totals"]')).toContain('Khách trả trước400.000');
    expect(screen.root().querySelector('mep-data-table tbody a')?.getAttribute('href')).toBe(
      `/accounting/open-items?tab=items&partnerType=CUSTOMER&partnerId=${CUSTOMER}`,
    );
  });

  it('từng khoản: mặc định chỉ khoản còn mở; "đã quá hạn" vẫn là còn mở', async () => {
    screen = accountingScreen(CLERK);
    await screen.open(`/accounting/open-items?tab=items&partnerType=CUSTOMER&partnerId=${CUSTOMER}`);
    const asked = screen.request('GET', '/api/open-items');
    expect(asked.request.params.get('status')).toBe('OPEN');
    expect(asked.request.params.get('overdue')).toBe('false');
    await screen.reply(asked, pageOf([openItem(), openItem({ id: 'k2', side: 'CREDIT', sourceDocType: 'RECEIPT' })]));
    expect(screen.text('mep-data-table')).toContain('Hóa đơn bán HDB-2026-000001');
    expect(linkTo(screen, 'Khớp các khoản của đối tác này')).toBe(
      `/accounting/open-items/clear?partnerType=CUSTOMER&partnerId=${CUSTOMER}`,
    );
    await screen.go('/accounting/open-items?tab=items&state=OVERDUE');
    const later = screen.request('GET', '/api/open-items');
    expect(later.request.params.get('status')).toBe('OPEN');
    expect(later.request.params.get('overdue')).toBe('true');
  });

  describe('khớp tay', () => {
    const open = async () => {
      screen = accountingScreen(CLERK);
      await screen.open(`/accounting/open-items/clear?partnerType=CUSTOMER&partnerId=${CUSTOMER}`);
      await screen.reply(
        screen.request('GET', '/api/open-items'),
        pageOf([
          openItem(),
          openItem({
            id: 'k2',
            side: 'CREDIT',
            openAmount: '1000000',
            sourceDocType: 'RECEIPT',
            sourceDocNo: 'PT-2026-000001',
          }),
          openItem({ id: 'k3', accountCode: '1318', openAmount: '7000000' }),
        ]),
      );
      await screen.nameLabels();
    };

    it('tích bên kia thì điền sẵn đúng phần còn thiếu; hai bên bằng nhau mới gửi được', async () => {
      await open();
      // Khoản ở tài khoản khác không lẫn vào.
      expect(checks()).toHaveLength(2);
      const send = () =>
        Array.from(screen.root().querySelectorAll('button')).find((b) => b.textContent.trim() === 'Khớp');
      expect(send()?.disabled).toBe(true);
      await tick(1);
      expect(screen.text('[data-testid="clear-problem"]')).toContain('Bên Có nhiều hơn 1.000.000');
      await tick(0);
      expect(send()?.disabled).toBe(false);
      await screen.click('Khớp');
      const sent = screen.request('POST', '/api/open-item-clearings');
      expect(sent.request.body).toEqual({
        items: [
          { openItemId: 'k1', amount: '1000000' },
          { openItemId: 'k2', amount: '1000000' },
        ],
        note: null,
      });
      await screen.reply(sent, { clearing: clearing(), lines: clearingLines }, 1, 201);
      expect(screen.notifier.infos).toEqual(['Đã khớp công nợ']);
      // Bảng phải theo số còn mở mới, không giữ số trước khi khớp.
      await screen.reply(screen.request('GET', '/api/open-items'), pageOf([openItem({ openAmount: '2000000' })]));
      expect(screen.text('mep-open-item-table')).toContain('2.000.000');
      expect(screen.text('mep-open-item-table')).not.toContain('3.000.000');
      expect(checks()).toHaveLength(1);
      expect(checks()[0]?.checked).toBe(false);
    });

    it('lõi từ chối thì nêu lý do ngay trên trang', async () => {
      await open();
      await tick(1);
      await tick(0);
      await screen.click('Khớp');
      await screen.problem(screen.request('POST', '/api/open-item-clearings'), 422, 'MEP-ACC-CLEARING-INVALID', [
        { field: 'items[0].amount', message: 'Khoản này chỉ còn mở 500.000' },
      ]);
      expect(screen.text('mep-problem-note')).toContain('Khoản này chỉ còn mở 500.000');
    });
  });

  it('một khoản: chứng từ gốc và các lần khớp', async () => {
    screen = accountingScreen([...READER, 'accounting.journal:read']);
    await screen.open('/accounting/open-items/k1');
    await screen.reply(screen.request('GET', '/api/open-items/k1'), {
      item: openItem({ openAmount: '2000000' }),
      clearings: [
        {
          clearingId: CLEARING,
          kind: 'NETTING',
          status: 'ACTIVE',
          amount: '1000000',
          createdAt: '2026-12-31T01:00:00Z',
        },
      ],
    });
    expect(screen.text('[data-testid="open-amount"]')).toBe('2.000.000');
    expect(screen.text('[data-testid="clearings"]')).toContain('Bù trừ công nợ');
    expect(linkTo(screen, 'Mở chứng từ')).toBe('/sales/invoices/hd-1');
    expect(linkTo(screen, 'Mở bút toán')).toBe('/accounting/entries/but-toan');
    expect(linkTo(screen, 'Khớp công nợ')).toBeNull();
  });

  describe('lần khớp', () => {
    const open = async (view: object) => {
      screen = accountingScreen([...READER, 'accounting.open-item:cancel']);
      await screen.open(`/accounting/open-items/clearings/${CLEARING}`);
      await screen.reply(screen.request('GET', `/api/open-item-clearings/${CLEARING}`), {
        clearing: view,
        lines: clearingLines,
      });
    };

    it('hủy kèm lý do, đúng phiên bản đang xem', async () => {
      await open(clearing());
      expect(screen.text('[data-testid="clearing-lines"]')).toContain('Hóa đơn bán HDB-2026-000001');
      screen.notifier.answer = { comment: 'Khớp nhầm hóa đơn' };
      await screen.click('Hủy lần khớp');
      const sent = screen.request('POST', `/api/open-item-clearings/${CLEARING}/cancel`);
      expect(sent.request.headers.get('If-Match')).toBe('"3"');
      expect(sent.request.body).toEqual({ reason: 'Khớp nhầm hóa đơn' });
      await screen.reply(sent, { clearing: clearing({ status: 'CANCELLED' }), lines: clearingLines });
      expect(screen.pending(`/api/open-item-clearings/${CLEARING}`)).toHaveLength(1);
    });

    it('lần khớp của chứng từ bù trừ thì chỉ đường, không có nút hủy', async () => {
      await open(clearing({ kind: 'NETTING' }));
      expect(screen.buttons()).not.toContain('Hủy lần khớp');
      expect(screen.text()).toContain('lập phiếu đảo cho chứng từ đó');
    });
  });
});
