import type { SalesInvoiceView, SalesReturnLineView, SalesReturnView } from '@api/generated';
import { approval, linkTo } from '@core/testing/documents';
import { pageOf, pick, select } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { salesScreen } from '../common/sales-screen';

const ID = '01900000-0000-7000-8000-0000000000e1';
const INVOICE = '01900000-0000-7000-8000-0000000000a1';
const URL = `/api/sales-returns/${ID}`;
const START = `/sales/returns/new?invoiceId=${INVOICE}`;
const SELLER = [
  'sales.return:read',
  'sales.return:create',
  'sales.invoice:read',
  'inventory.stock-move:read',
  'inventory.stock-move:create',
];
const MANAGER = ['sales.return:read', 'sales.return:approve', 'sales.invoice:read'];

const invoiceLine = (id: string, itemId: string) => ({ id, itemId, unitPrice: '120000', quantity: '3' });
const invoice = {
  id: INVOICE,
  docNo: 'HDB-2026-000001',
  customerId: 'k1',
  einvoiceSeries: '1C26TMP',
  einvoiceNo: '125',
  einvoiceDate: '2026-12-28',
  lines: [invoiceLine('h1', 'ghe'), invoiceLine('h2', 'ban')],
} as unknown as SalesInvoiceView;
const left = (invoiceLineId: string, remainingQuantity: string, remainingAmount: string) => ({
  invoiceLineId,
  itemId: 'ghe',
  lineNo: 1,
  remainingQuantity,
  remainingAmount,
  remainingVat: '0',
});
const line = (extra: Partial<SalesReturnLineView> = {}): SalesReturnLineView => ({
  id: 'l1',
  lineNo: 1,
  invoiceLineId: 'h1',
  itemId: 'ghe',
  quantity: '1',
  receivedQuantity: null,
  amount: '120000',
  vatRate: '10',
  vatAmount: '12000',
  ...extra,
});
const salesReturn = (extra: Partial<SalesReturnView> = {}): SalesReturnView => ({
  id: ID,
  docNo: null,
  docDate: '2026-12-29',
  orgUnitId: 'cn-a',
  status: 'DRAFT',
  kind: 'RETURN',
  invoiceId: INVOICE,
  customerId: 'k1',
  warehouseId: 'kho1',
  reason: 'Ghế gãy chân',
  amount: '120000',
  vatAmount: '12000',
  totalAmount: '132000',
  buyer: null,
  einvoiceStatus: null,
  einvoiceFailure: null,
  einvoiceSeries: null,
  einvoiceNo: null,
  einvoiceDate: null,
  einvoiceLookupCode: null,
  einvoiceError: null,
  cancellation: null,
  lines: [line()],
  version: 1,
  ...extra,
});

describe('màn hình hàng trả lại, giảm giá', () => {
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

  async function source(lines = [left('h1', '2', '240000'), left('h2', '3', '360000')]): Promise<void> {
    await screen.reply(screen.request('GET', `/api/sales-invoices/${INVOICE}`), invoice);
    const wanted = screen.request('GET', '/api/sales-returns/returnable-lines');
    expect(wanted.request.params.get('invoiceId')).toBe(INVOICE);
    await screen.reply(wanted, lines);
    await screen.nameLabels();
  }
  async function openForm(lines?: ReturnType<typeof left>[]): Promise<void> {
    screen = salesScreen(SELLER);
    await screen.open(START);
    await source(lines);
  }
  async function openPage(view: SalesReturnView, permissions = SELLER): Promise<void> {
    screen = salesScreen(permissions);
    await screen.open(`/sales/returns/${ID}`);
    await screen.reply(screen.request('GET', URL), view, 3);
    await screen.reply(
      screen.request('GET', `/api/documents/SALES_RETURN/${ID}/approval`),
      approval({ status: view.status, canApprove: true }),
    );
    await screen.reply(screen.request('GET', `${URL}/history`), []);
    for (const target of screen.pending('/api/stock-moves')) {
      await screen.reply(target, pageOf([]));
    }
    await screen.nameLabels();
  }

  it('danh sách: loại, hóa đơn điều chỉnh, tình trạng phát hành', async () => {
    screen = salesScreen(SELLER);
    await screen.open('/sales/returns?kind=ALLOWANCE');
    const list = screen.request('GET', '/api/sales-returns');
    expect(list.request.params.get('kind')).toBe('ALLOWANCE');
    await screen.reply(
      list,
      pageOf([
        { ...salesReturn({ kind: 'ALLOWANCE', einvoiceStatus: 'ISSUED', einvoiceNo: '126' }), cancelledAt: null },
      ]),
    );
    const texts = Array.from(screen.root().querySelectorAll('td')).map((td) => td.textContent.trim());
    expect(texts).toEqual(expect.arrayContaining(['Giảm giá', '126', 'Đã phát hành']));
    expect(linkTo(screen, 'Lập trả lại, giảm giá')).toBe('/sales/returns/new');
  });

  it('tự chọn hóa đơn: chỉ gợi ý hóa đơn bán hàng đã ghi sổ, chưa bị thay thế', async () => {
    screen = salesScreen(SELLER);
    await screen.open('/sales/returns/new');
    await pick(screen, 'Hóa đơn bán', '/api/sales-invoices', [
      { ...invoice, id: 'cu', replacementId: 'moi' },
      { ...invoice, replacementId: null },
    ]);
    await source();
    expect(screen.text('.mep-facts')).toContain('1C26TMP 125');
  });

  it('trả lại: tích dòng thì điền phần còn trả được; vượt thì nhắc; chỉ gửi dòng đã tích', async () => {
    await openForm();
    input('picked', 1).click();
    await screen.settle();
    expect(input('quantity', 1).value).toBe('3');
    await screen.type(input('quantity', 1), '4');
    expect(cells('quantity')[1]!.textContent).toContain('Vượt phần còn lại');
    await screen.type(input('quantity', 1), '1');
    expect(screen.text('.mep-form-total')).toContain('120.000');
    await pick(screen, 'Kho nhận hàng về', '/api/warehouses', [{ id: 'kho1', code: 'K1', name: 'Kho A' }]);
    await screen.type(screen.field('Lý do'), 'Bàn xước mặt');
    await screen.click('Lưu nháp');
    const post = screen.request('POST', '/api/sales-returns');
    expect(post.request.body).toMatchObject({
      kind: 'RETURN',
      invoiceId: INVOICE,
      warehouseId: 'kho1',
      reason: 'Bàn xước mặt',
      lines: [{ invoiceLineId: 'h2', quantity: '1', amount: null }],
    });
    await screen.problem(post, 409, 'MEP-SAL-RETURN-EXCEEDS-INVOICE', [
      { field: 'lines[0].quantity', message: 'Hóa đơn chỉ còn 0' },
    ]);
    expect(cells('quantity')[1]!.textContent).toContain('Hóa đơn chỉ còn 0');
  });

  it('giảm giá: không hỏi kho, nhập số tiền', async () => {
    await openForm();
    await select(screen, 'Loại', 'ALLOWANCE');
    expect(screen.text()).not.toContain('Kho nhận hàng về');
    await screen.type(screen.field('Lý do'), 'Giao chậm');
    await screen.click('Lưu nháp');
    expect(screen.text()).toContain('Chọn ít nhất một dòng của hóa đơn');
    input('picked').click();
    await screen.settle();
    await screen.type(input('amount'), '50.000');
    await screen.click('Lưu nháp');
    expect(screen.request('POST', '/api/sales-returns').request.body).toMatchObject({
      kind: 'ALLOWANCE',
      warehouseId: null,
      lines: [{ invoiceLineId: 'h1', quantity: null, amount: '50000' }],
    });
  });

  it('dòng đã trả hết không hiện; hết cả hóa đơn thì nói rõ', async () => {
    await openForm([left('h1', '0', '0'), left('h2', '3', '360000')]);
    expect(cells('itemId')).toHaveLength(1);
    screen.dispose();
    await openForm([left('h1', '0', '0'), left('h2', '0', '0')]);
    expect(screen.text()).toContain('không còn gì để lập');
  });

  it('sửa bản nháp: đúng dòng đã lưu, không gửi loại và hóa đơn gốc', async () => {
    await openPage(salesReturn());
    await source();
    await screen.click('Sửa');
    expect(input('picked', 0).checked).toBe(true);
    expect(input('quantity').value).toBe('1');
    await screen.click('Lưu nháp');
    const put = screen.request('PUT', URL);
    expect(put.request.body).toEqual({
      docDate: '2026-12-29',
      warehouseId: 'kho1',
      reason: 'Ghế gãy chân',
      lines: [{ invoiceLineId: 'h1', quantity: '1', amount: null }],
    });
  });

  it('đã duyệt: số đã về kho, nút lập phiếu nhập; về đủ thì hết nút', async () => {
    const approved = { status: 'APPROVED', docNo: 'TL-2026-000001', einvoiceStatus: 'PENDING_ISSUE' } as const;
    await openPage(salesReturn(approved));
    expect(screen.text('mep-einvoice-note')).toContain('Đang gửi phát hành hóa đơn điều chỉnh');
    expect(cells('receivedQuantity')[0]!.textContent).toContain('0 / 1');
    expect(linkTo(screen, 'Lập phiếu nhập kho')).toBe(
      `/inventory/moves/new?sourceDocType=SALES_RETURN&sourceDocId=${ID}&moveType=SALES_RETURN`,
    );
    screen.dispose();
    await openPage(salesReturn({ ...approved, lines: [line({ receivedQuantity: '1' })] }));
    expect(linkTo(screen, 'Lập phiếu nhập kho')).toBeNull();
  });

  it('bị từ chối: trưởng phòng gửi lại hoặc hủy, được dặn đảo phiếu nhập trước', async () => {
    await openPage(
      salesReturn({
        status: 'APPROVED',
        docNo: 'TL-2026-000001',
        einvoiceStatus: 'FAILED',
        einvoiceFailure: 'REJECTED',
        einvoiceError: 'Thiếu địa chỉ.',
      }),
      MANAGER,
    );
    screen.notifier.answer = { comment: 'Khách đổi ý giữ hàng' };
    await screen.click('Hủy');
    expect(screen.notifier.questions[0]!.message).toContain('đảo phiếu nhập trước');
    expect(screen.request('POST', `${URL}/cancel`).request.body).toEqual({ reason: 'Khách đổi ý giữ hàng' });
  });
});
