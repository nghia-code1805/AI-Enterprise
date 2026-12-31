import type {
  DeliveryLineView,
  SalesInvoiceIncomeLineView,
  SalesInvoiceLineView,
  SalesInvoiceView,
} from '@api/generated';
import { approval, linkTo } from '@core/testing/documents';
import { pageOf, pick, select } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { salesScreen } from '../common/sales-screen';

const ID = '01900000-0000-7000-8000-0000000000a1';
const OLD = '01900000-0000-7000-8000-0000000000a0';
const CUSTOMER = '01900000-0000-7000-8000-0000000000b1';
const UNIT = '01900000-0000-7000-8000-0000000000c1';
const OTHER_UNIT = '01900000-0000-7000-8000-0000000000c2';
const ORDER = '01900000-0000-7000-8000-0000000000d1';
const URL = `/api/sales-invoices/${ID}`;
const START = `/sales/invoices/new?kind=GOODS&customerId=${CUSTOMER}&orgUnitId=${UNIT}`;
const CLERK = [
  'sales.invoice:read',
  'sales.invoice:create',
  'sales.return:read',
  'sales.order:read',
  'inventory.stock-move:read',
  'masterdata.customer:read',
];
const CHIEF = ['sales.invoice:read', 'sales.invoice:approve', 'sales.return:read'];

const delivery = (extra: Partial<DeliveryLineView> = {}): DeliveryLineView => ({
  id: 'g1',
  baseQuantity: '3',
  deliveredOn: '2026-12-24',
  invoicedQuantity: '0',
  itemId: 'ghe',
  orgUnitId: UNIT,
  remainingQuantity: '3',
  salesOrderId: ORDER,
  salesOrderLineId: 'dl1',
  stockMoveId: 'px1',
  unitPrice: '120000',
  vatCategory: 'STANDARD',
  warehouseId: 'kho1',
  ...extra,
});
const line = (extra: Partial<SalesInvoiceLineView> = {}): SalesInvoiceLineView => ({
  id: 'l1',
  lineNo: 1,
  itemId: 'ghe',
  deliveryLineId: 'g1',
  deliveredOn: '2026-12-24',
  salesOrderId: ORDER,
  salesOrderLineId: 'dl1',
  stockMoveId: 'px1',
  quantity: '3',
  unitPrice: '120000',
  amount: '360000',
  vatCategory: 'STANDARD',
  vatRate: '10',
  vatAmount: '36000',
  ...extra,
});
const income = (extra: Partial<SalesInvoiceIncomeLineView> = {}): SalesInvoiceIncomeLineView => ({
  id: 'k1',
  lineNo: 1,
  description: 'Bán máy cưa cũ',
  unit: 'Chiếc',
  quantity: '1',
  unitPrice: '5000000',
  amount: '5000000',
  vatCategory: 'EXEMPT',
  vatRate: '0',
  vatAmount: '0',
  accountCode: '711',
  ...extra,
});
const invoice = (extra: Partial<SalesInvoiceView> = {}): SalesInvoiceView => ({
  id: ID,
  docNo: null,
  docDate: '2026-12-28',
  orgUnitId: UNIT,
  status: 'DRAFT',
  kind: 'GOODS',
  customerId: CUSTOMER,
  description: 'Bán ghế',
  amount: '360000',
  vatAmount: '36000',
  totalAmount: '396000',
  paymentTermDays: 30,
  dueDate: null,
  buyer: null,
  einvoiceStatus: null,
  einvoiceFailure: null,
  einvoiceSeries: null,
  einvoiceNo: null,
  einvoiceDate: null,
  einvoiceLookupCode: null,
  einvoiceError: null,
  cancellation: null,
  replacement: null,
  replacementId: null,
  lines: [line()],
  incomeLines: [],
  version: 1,
  ...extra,
});
const ISSUED: Partial<SalesInvoiceView> = {
  status: 'POSTED',
  docNo: 'HDB-2026-000001',
  einvoiceStatus: 'ISSUED',
  einvoiceSeries: '1C26TMP',
  einvoiceNo: '125',
  einvoiceDate: '2026-12-28',
  einvoiceLookupCode: 'TRA1',
  dueDate: '2027-01-27',
  buyer: { name: 'Cơ khí A', address: 'Hà Nội', taxCode: '0101234567' },
};
const FAILED: Partial<SalesInvoiceView> = {
  status: 'APPROVED',
  docNo: 'HDB-2026-000001',
  einvoiceStatus: 'FAILED',
  einvoiceError: 'Sai mã số thuế người mua.',
};
const customer = (taxCode: string | null) => ({ id: CUSTOMER, code: 'KH1', name: 'Cơ khí A', taxCode });

describe('màn hình hóa đơn bán', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  const cells = (field: string) => Array.from(screen.root().querySelectorAll(`td[data-field="${field}"]`));
  const input = (field: string, row = 0) => cells(field)[row]!.querySelector<HTMLInputElement>('input')!;

  async function openForm(rows: object[], url = START): Promise<void> {
    screen = salesScreen(CLERK);
    await screen.open(url);
    await screen.reply(screen.request('GET', '/api/delivery-lines'), pageOf(rows));
    await screen.nameLabels();
  }
  async function openPage(view: SalesInvoiceView, permissions = CLERK, returns: object[] = []): Promise<void> {
    screen = salesScreen(permissions);
    await screen.open(`/sales/invoices/${ID}`);
    await screen.reply(screen.request('GET', URL), view, 3);
    await screen.reply(
      screen.request('GET', `/api/documents/SALES_INVOICE/${ID}/approval`),
      approval({ status: view.status, canApprove: permissions.includes('sales.invoice:approve') }),
    );
    await screen.reply(screen.request('GET', `${URL}/history`), []);
    for (const target of screen.pending('/api/sales-returns')) {
      await screen.reply(target, pageOf(returns));
    }
    await screen.nameLabels();
  }
  const button = (label: string) =>
    Array.from(screen.root().querySelectorAll('button')).find((found) => found.textContent.trim() === label);

  it('danh sách: số hóa đơn điện tử, tình trạng phát hành bằng chữ; lọc theo phát hành', async () => {
    screen = salesScreen(CLERK);
    await screen.open('/sales/invoices?einvoiceStatus=FAILED');
    const list = screen.request('GET', '/api/sales-invoices');
    expect(list.request.params.get('einvoiceStatus')).toBe('FAILED');
    const row = (extra: object) => ({ ...invoice(ISSUED), cancelledAt: null, replacesId: null, ...extra });
    await screen.reply(
      list,
      pageOf([
        row({}),
        row({ id: 'd2', ...FAILED, einvoiceFailure: 'REJECTED', einvoiceNo: null, einvoiceSeries: null }),
        row({ id: 'd3', ...FAILED, einvoiceFailure: 'UNDELIVERED', replacesId: OLD }),
        row({ id: 'd4', ...FAILED, einvoiceFailure: 'REJECTED', cancelledAt: '2026-12-29T01:00:00Z' }),
      ]),
    );
    const texts = Array.from(screen.root().querySelectorAll('td')).map((td) => td.textContent.trim());
    expect(texts).toContain('1C26TMP 125');
    for (const text of ['Đã phát hành', 'Bị từ chối', 'Chưa gửi được', 'Đã hủy', 'Bán hàng (thay thế)']) {
      expect(texts).toContain(text);
    }
    expect(linkTo(screen, 'Lập hóa đơn bán')).toBe('/sales/invoices/new');
  });

  it('chờ lập hóa đơn: mỗi khách hàng, đơn vị một dòng, nút mở form đã điền sẵn', async () => {
    screen = salesScreen(CLERK);
    await screen.open('/sales/invoices?tab=awaiting');
    await screen.problem(screen.request('GET', '/api/delivery-lines/awaiting-invoice'), 503, 'MEP-API-BUSY');
    await screen.click('Thử lại');
    await screen.reply(screen.request('GET', '/api/delivery-lines/awaiting-invoice'), {
      items: [{ customerId: CUSTOMER, orgUnitId: UNIT, deliveries: 3, lines: 4, oldest: '2026-12-24' }],
      more: true,
    });
    expect(screen.text('table')).toContain('3 lần giao, 4 dòng hàng');
    expect(linkTo(screen, 'Lập hóa đơn')).toBe(START);
    expect(screen.text()).toContain('chưa hiện hết');
  });

  it('chờ lập hóa đơn: không có quyền lập thì chỉ xem; hết hàng chờ thì nói rõ', async () => {
    screen = salesScreen(CHIEF);
    await screen.open('/sales/invoices?tab=awaiting');
    await screen.reply(screen.request('GET', '/api/delivery-lines/awaiting-invoice'), { items: [], more: false });
    expect(screen.text()).toContain('Không có hàng nào đang chờ hóa đơn');
  });

  describe('lập hóa đơn bán hàng', () => {
    it('tích sẵn mọi lần giao; bỏ tích, sửa số thì chỉ gửi đúng phần còn lại', async () => {
      await openForm([delivery(), delivery({ id: 'g2', itemId: 'ban', remainingQuantity: '2' })]);
      expect(input('quantity').value).toBe('3');
      expect(screen.text('.mep-form-total')).toContain('600.000');
      input('picked', 0).click();
      await screen.settle();
      await screen.type(input('quantity', 1), '1');
      expect(cells('quantity')[1]!.textContent).toContain('Chưa có hóa đơn: 2');
      expect(screen.text('.mep-form-total')).toContain('120.000');
      await screen.type(screen.field('Diễn giải'), 'Bán bàn');
      await screen.click('Lưu nháp');
      const post = screen.request('POST', '/api/sales-invoices');
      expect(post.request.body).toMatchObject({
        kind: 'GOODS',
        customerId: CUSTOMER,
        orgUnitId: UNIT,
        description: 'Bán bàn',
        lines: [{ deliveryLineId: 'g2', quantity: '1' }],
        incomeLines: null,
      });
      await screen.problem(post, 409, 'MEP-SAL-INVOICE-QUANTITY-EXCEEDED', [
        { field: 'lines[0].quantity', message: 'Chỉ còn 0' },
      ]);
      expect(cells('quantity')[1]!.textContent).toContain('Chỉ còn 0');
    });

    it('mở từ đơn bán thì chỉ tích hàng của đơn đó; bỏ hết thì không gửi', async () => {
      await openForm(
        [delivery({ id: 'g0', salesOrderId: 'khac' }), delivery()],
        `/sales/invoices/new?customerId=${CUSTOMER}&orgUnitId=${UNIT}&salesOrderId=${ORDER}`,
      );
      expect(input('picked', 0).checked).toBe(false);
      expect(input('picked', 1).checked).toBe(true);
      await screen.type(screen.field('Diễn giải'), 'Bán ghế');
      await screen.click('Bỏ chọn hết');
      await screen.click('Lưu nháp');
      expect(screen.pending('/api/sales-invoices')).toHaveLength(0);
      expect(screen.text()).toContain('Chọn ít nhất một lần giao hàng');
    });

    it('tự chọn khách hàng: có hàng ở một đơn vị thì điền đơn vị; hai đơn vị thì nhắc', async () => {
      screen = salesScreen(CLERK);
      await screen.open('/sales/invoices/new');
      expect(screen.text()).toContain('Chọn khách hàng để thấy hàng đã giao');
      await pick(screen, 'Khách hàng', '/api/customers', [customer(null)]);
      const wanted = screen.request('GET', '/api/delivery-lines');
      expect(wanted.request.params.get('customerId')).toBe(CUSTOMER);
      await screen.reply(wanted, pageOf([delivery(), delivery({ id: 'g2', orgUnitId: OTHER_UNIT })]));
      expect(screen.text('[data-testid="deliveries-hint"]')).toContain('nhiều đơn vị');
      expect(cells('itemId')).toHaveLength(0);
    });

    it('hàng ở đơn vị khác không lẫn vào; tải lỗi thì thử lại được', async () => {
      screen = salesScreen(CLERK);
      await screen.open(START);
      await screen.problem(screen.request('GET', '/api/delivery-lines'), 503, 'MEP-API-BUSY');
      await screen.click('Thử lại');
      await screen.reply(
        screen.request('GET', '/api/delivery-lines'),
        pageOf([delivery(), delivery({ id: 'g2', orgUnitId: OTHER_UNIT })]),
      );
      expect(cells('itemId')).toHaveLength(1);
      expect(screen.text('[data-testid="deliveries-hint"]')).toContain('Còn 1 dòng hàng bán ở đơn vị khác');
    });
  });

  it('hóa đơn thu nhập khác: dòng ghi tay, tài khoản 711 điền sẵn', async () => {
    screen = salesScreen(CLERK);
    await screen.open(`/sales/invoices/new?kind=OTHER_INCOME&customerId=${CUSTOMER}&orgUnitId=${UNIT}`);
    for (const target of screen.pending('/api/postable-accounts')) {
      await screen.reply(target, { items: [{ code: '711', name: 'Thu nhập khác' }] });
    }
    await screen.type(screen.field('Diễn giải'), 'Bán máy cũ');
    await screen.type(screen.field('Nội dung'), 'Máy cưa cũ');
    await screen.type(screen.field('Đơn vị tính'), 'Chiếc');
    await screen.type(screen.field('Đơn giá, chưa thuế'), '5.000.000');
    expect(screen.text('.mep-form-total')).toContain('5.000.000');
    await screen.click('Lưu nháp');
    const post = screen.request('POST', '/api/sales-invoices');
    expect(post.request.body).toMatchObject({
      kind: 'OTHER_INCOME',
      lines: null,
      incomeLines: [
        {
          description: 'Máy cưa cũ',
          unit: 'Chiếc',
          quantity: '1',
          unitPrice: '5000000',
          vatCategory: 'STANDARD',
          accountCode: '711',
        },
      ],
    });
  });

  describe('trang hóa đơn', () => {
    it('bản nháp: thuế ghi bằng số phần trăm, có đường sang đơn bán và phiếu xuất; sửa tích đúng dòng đã lưu', async () => {
      await openPage(invoice());
      expect(screen.text('mep-line-grid')).toContain('10%');
      expect(screen.text('.mep-facts')).toContain('30 ngày từ ngày phát hành');
      const links = Array.from(screen.root().querySelectorAll('[data-testid="related"] a')).map((a) =>
        a.getAttribute('href'),
      );
      expect(links).toEqual([`/sales/orders/${ORDER}`, '/inventory/moves/px1']);
      await screen.click('Sửa');
      await screen.reply(
        screen.request('GET', '/api/delivery-lines'),
        pageOf([delivery(), delivery({ id: 'g2', itemId: 'ban' })]),
      );
      expect(input('picked', 0).checked).toBe(true);
      expect(input('picked', 1).checked).toBe(false);
      await screen.click('Lưu nháp');
      const put = screen.request('PUT', URL);
      expect(put.request.headers.get('If-Match')).toBe('"3"');
      expect((put.request.body as { lines: unknown[] }).lines).toEqual([{ deliveryLineId: 'g1', quantity: '3' }]);
    });

    it('duyệt thì hỏi lại, nói rõ là gửi phát hành ngay', async () => {
      await openPage(invoice({ status: 'PENDING_APPROVAL' }), CHIEF);
      await screen.click('Duyệt');
      expect(screen.notifier.questions[0]!.message).toContain('gửi phát hành hóa đơn điện tử ngay');
      screen.request('POST', `${URL}/approve`);
    });

    it('đang gửi phát hành: nói đang chờ, tự đổi khi có kết quả', async () => {
      await openPage(invoice({ status: 'APPROVED', docNo: 'HDB-2026-000001', einvoiceStatus: 'PENDING_ISSUE' }), CHIEF);
      expect(screen.text('mep-einvoice-note')).toContain('Đang gửi phát hành hóa đơn điện tử');
      expect(button('Gửi lại')).toBeUndefined();
      screen.change('sal.invoice', [ID]);
      await new Promise((resolve) => setTimeout(resolve, 320));
      await screen.reply(screen.request('GET', URL), invoice({ ...ISSUED, status: 'APPROVED' }), 4);
      expect(screen.text('mep-einvoice-note')).toContain('Đã phát hành số 125, ký hiệu 1C26TMP');
      expect(screen.text('mep-einvoice-note')).toContain('Đang chờ ghi sổ');
    });

    it('đã phát hành: tải XML, lập thay thế; người bán hàng lập được trả lại', async () => {
      await openPage(invoice(ISSUED), [...CLERK, 'sales.return:create']);
      expect(button('Tải XML')).toBeDefined();
      expect(linkTo(screen, 'Lập thay thế')).toBe(`/sales/invoices/${ID}/replace`);
      expect(linkTo(screen, 'Lập trả lại, giảm giá')).toBe(`/sales/returns/new?invoiceId=${ID}`);
      expect(screen.text('.mep-facts')).toContain('mã số thuế 0101234567');
    });

    it('đã ghi sổ: người thu tiền lập phiếu thu với hóa đơn chọn sẵn, và thấy các phiếu thu', async () => {
      const posted = invoice({ ...ISSUED, status: 'POSTED' });
      await openPage(posted, [...CLERK, 'finance.receipt:read', 'finance.bank-receipt:create']);
      const asked = screen.request('GET', '/api/receipts');
      expect(asked.request.params.get('settleDocId')).toBe(ID);
      await screen.reply(asked, pageOf([{ id: 'pt1', status: 'POSTED' }]));
      expect(linkTo(screen, 'Lập phiếu thu')).toBe(
        `/finance/receipts/new?kind=CUSTOMER&customerId=${posted.customerId}&settleDocId=${ID}`,
      );
      expect(screen.root().querySelector('[data-testid="related"] a[href="/finance/receipts/pt1"]')).not.toBeNull();
    });

    it('đã có hàng trả lại thì không mời lập thay thế; chứng từ đã hủy thì vẫn mời', async () => {
      const back = (cancelledAt: string | null) => ({ id: 't1', status: 'APPROVED', cancelledAt });
      await openPage(invoice(ISSUED), CLERK, [back(null)]);
      expect(linkTo(screen, 'Lập thay thế')).toBeNull();
      expect(screen.text('[data-testid="related"]')).toContain('Hàng bán trả lại, giảm giá');
      screen.dispose();
      await openPage(invoice(ISSUED), CLERK, [back('2026-12-29T01:00:00Z')]);
      expect(linkTo(screen, 'Lập thay thế')).not.toBeNull();
    });

    it('đã có hóa đơn thay thế: dẫn sang, không lập thêm gì', async () => {
      await openPage(invoice({ ...ISSUED, replacementId: OLD }), [...CLERK, 'sales.return:create']);
      expect(screen.text('[data-testid="invoice-replaced"]')).toContain('Đã có hóa đơn thay thế');
      expect(linkTo(screen, 'Lập thay thế')).toBeNull();
      expect(linkTo(screen, 'Lập trả lại, giảm giá')).toBeNull();
    });

    it('bị từ chối: nêu lý do, gửi lại hoặc hủy kèm lý do', async () => {
      await openPage(invoice({ ...FAILED, einvoiceFailure: 'REJECTED' }), CHIEF);
      expect(screen.text('mep-einvoice-note')).toContain('Bị từ chối: Sai mã số thuế người mua.');
      screen.notifier.answer = { comment: 'Lập nhầm khách hàng' };
      await screen.click('Hủy');
      expect(screen.notifier.questions[0]).toMatchObject({ danger: true, comment: { minLength: 10, required: true } });
      const cancel = screen.request('POST', `${URL}/cancel`);
      expect(cancel.request.body).toEqual({ reason: 'Lập nhầm khách hàng' });
      expect(cancel.request.headers.get('If-Match')).toBe('"3"');
      await screen.reply(
        cancel,
        invoice({
          ...FAILED,
          einvoiceFailure: 'REJECTED',
          cancellation: { cancelledAt: '2026-12-29T01:00:00Z', cancelledBy: 'u1', reason: 'Lập nhầm khách hàng' },
        }),
        4,
      );
      expect(screen.text('mep-einvoice-note')).toContain('Lý do: Lập nhầm khách hàng');
      expect(button('Gửi lại')).toBeUndefined();
    });

    it('chưa gửi được: chỉ gửi lại, dặn không lập chứng từ mới', async () => {
      await openPage(invoice({ ...FAILED, einvoiceFailure: 'UNDELIVERED' }), CHIEF);
      expect(screen.text('mep-einvoice-note')).toContain('không lập chứng từ mới');
      expect(button('Hủy')).toBeUndefined();
      await screen.click('Gửi lại');
      expect(screen.notifier.questions[0]!.message).toContain('không phát hành hai lần');
      const again = screen.request('POST', `${URL}/reissue`);
      expect(again.request.body).toBeNull();
      expect(again.request.headers.get('If-Match')).toBe('"3"');
    });

    it('người không duyệt được hóa đơn thì không thấy nút gửi lại, hủy', async () => {
      await openPage(invoice({ ...FAILED, einvoiceFailure: 'REJECTED' }));
      expect(button('Gửi lại')).toBeUndefined();
      expect(button('Hủy')).toBeUndefined();
    });
  });

  describe('hóa đơn thay thế', () => {
    async function openReplacement(old: SalesInvoiceView, taxCode: string | null = '0101234567'): Promise<void> {
      screen = salesScreen(CLERK);
      await screen.open(`/sales/invoices/${ID}/replace`);
      await screen.reply(screen.request('GET', URL), old, 3);
      await screen.reply(screen.request('GET', `/api/customers/${CUSTOMER}`), customer(taxCode));
      await screen.nameLabels();
    }

    it('hai cột đang sai và sửa thành; chỉ gửi dòng có sửa, lỗi về đúng dòng', async () => {
      await openReplacement(
        invoice({ ...ISSUED, lines: [line(), line({ id: 'l2', lineNo: 2, deliveryLineId: 'g2', itemId: 'ban' })] }),
      );
      expect(screen.text('[data-testid="replacement-unchanged"]')).toContain('Chưa có gì khác hóa đơn cũ');
      expect(cells('oldPrice')[1]!.textContent.trim()).toBe('120.000');
      await screen.type(input('unitPrice', 1), '110.000');
      expect(screen.root().querySelector('[data-testid="replacement-unchanged"]')).toBeNull();
      await screen.type(screen.field('Lý do thay thế'), 'Ghi sai đơn giá bàn');
      await screen.type(screen.field('Số văn bản thỏa thuận'), 'BB-01');
      await screen.click('Lưu nháp');
      const post = screen.request('POST', `${URL}/replace`);
      expect(post.request.body).toMatchObject({
        reason: 'Ghi sai đơn giá bàn',
        agreementNo: 'BB-01',
        description: 'Bán ghế',
        lines: [{ deliveryLineId: 'g2', unitPrice: '110000', vatCategory: 'STANDARD' }],
        incomeLines: null,
      });
      await screen.problem(post, 422, 'MEP-SAL-INVOICE-INVALID', [
        { field: 'lines[0].unitPrice', message: 'Đơn giá sai' },
      ]);
      expect(cells('unitPrice')[1]!.textContent).toContain('Đơn giá sai');
    });

    it('mã số thuế ở danh mục đã sửa thì tính là khác, không cần đổi dòng nào', async () => {
      await openReplacement(invoice(ISSUED), '0109999999');
      expect(screen.text('[data-testid="new-tax-code"]')).toBe('0109999999');
      expect(screen.root().querySelector('[data-testid="replacement-unchanged"]')).toBeNull();
    });

    it('hóa đơn thu nhập khác: hiện khoản cũ, gửi cả bộ khoản mới', async () => {
      await openReplacement(invoice({ ...ISSUED, kind: 'OTHER_INCOME', lines: [], incomeLines: [income()] }), null);
      expect(screen.text('mep-line-grid')).toContain('Bán máy cưa cũ');
      for (const target of screen.pending('/api/postable-accounts')) {
        await screen.reply(target, { items: [] });
      }
      await select(screen, 'Thuế', 'STANDARD');
      await screen.type(screen.field('Lý do thay thế'), 'Ghi sai loại thuế');
      await screen.click('Lưu nháp');
      const post = screen.request('POST', `${URL}/replace`);
      expect(post.request.body).toMatchObject({
        lines: null,
        incomeLines: [{ description: 'Bán máy cưa cũ', vatCategory: 'STANDARD', unitPrice: '5000000' }],
      });
      await screen.problem(post, 422, 'MEP-SAL-INVOICE-INVALID', [
        { field: 'incomeLines', message: 'Tổng tiền phải lớn hơn 0' },
      ]);
      expect(screen.text('.mep-form-error')).toContain('Tổng tiền phải lớn hơn 0');
    });

    it('sửa bản nháp thay thế: đi đường riêng, giữ phần đã sửa', async () => {
      const draft = invoice({
        lines: [line({ unitPrice: '110000' })],
        replacement: {
          replacesId: OLD,
          reason: 'Ghi sai đơn giá',
          agreementNo: 'BB-01',
          agreementDate: '2026-12-27',
          taxDate: '2026-12-20',
        },
      });
      await openPage(draft);
      expect(button('Sửa')).toBeUndefined();
      await screen.reply(screen.request('GET', `/api/sales-invoices/${OLD}`), invoice({ ...ISSUED, id: OLD }));
      await screen.reply(screen.request('GET', `/api/customers/${CUSTOMER}`), customer(null));
      await screen.nameLabels();
      expect(screen.text('.mep-facts')).toContain('BB-01');
      await screen.click('Sửa');
      expect(cells('oldPrice')[0]!.textContent.trim()).toBe('120.000');
      expect(input('unitPrice').value).toBe('110.000');
      await screen.click('Lưu nháp');
      const put = screen.request('PUT', `${URL}/replacement`);
      expect(put.request.body).toMatchObject({
        reason: 'Ghi sai đơn giá',
        agreementDate: '2026-12-27',
        lines: [{ deliveryLineId: 'g1', unitPrice: '110000', vatCategory: 'STANDARD' }],
      });
    });
  });
});
