import type { SupplierCreditNoteView } from '@api/generated';
import { approval, linkTo } from '@core/testing/documents';
import { pageOf, pick, select } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { purchasingScreen } from '../common/purchasing-screen';

const ID = '01900000-0000-7000-8000-0000000000d1';
const INVOICE = '01900000-0000-7000-8000-0000000000a1';
const ORDER = '01900000-0000-7000-8000-0000000000e1';
const URL = `/api/supplier-credit-notes/${ID}`;
const CLERK = [
  'purchasing.supplier-invoice:read',
  'purchasing.supplier-credit-note:read',
  'purchasing.supplier-credit-note:create',
  'purchasing.price:read',
  'purchasing.order:read',
];

const invoiceLine = (id: string, receiptLineId: string, quantity: string) => ({
  id,
  receiptLineId,
  itemId: `hang-${id}`,
  quantity,
  unitPrice: '21000',
  purchaseOrderId: ORDER,
});
const invoice = {
  id: INVOICE,
  docNo: 'HDMV-2026-000001',
  supplierId: 'ncc',
  invoiceSeries: '1C26TAA',
  invoiceNo: '125',
  invoiceDate: '2026-12-27',
  lines: [invoiceLine('l1', 'n1', '100'), invoiceLine('l2', 'n2', '50')],
};
const awaiting = {
  id: 'n1',
  baseQuantity: '100',
  returnedQuantity: '10',
  invoicedQuantity: '100',
  creditedQuantity: '0',
  state: 'AWAITING_CREDIT_NOTE',
};

const note = (extra: Partial<SupplierCreditNoteView> = {}): SupplierCreditNoteView => ({
  id: ID,
  docNo: null,
  docDate: '2026-12-29',
  orgUnitId: 'cn-a',
  status: 'DRAFT',
  kind: 'RETURN',
  supplierId: 'ncc',
  supplierInvoiceId: INVOICE,
  invoiceSeries: null,
  invoiceNo: 'DC1',
  invoiceDate: '2026-12-29',
  description: 'Trả thép gỉ',
  amount: '210000',
  vatAmount: '21000',
  totalAmount: '231000',
  provisionalAmount: '200000',
  reversalOfId: null,
  reversedById: null,
  warnings: [],
  lines: [
    {
      id: 'g1',
      lineNo: 1,
      supplierInvoiceLineId: 'l1',
      receiptLineId: 'n1',
      itemId: 'hang-l1',
      quantity: '10',
      amount: '210000',
      provisionalAmount: '200000',
      stockAdjustment: null,
      issuedAdjustment: null,
      vatRate: '10',
      vatAmount: '21000',
    },
  ],
  version: 1,
  ...extra,
});

describe('màn hình giảm công nợ nhà cung cấp', () => {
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
  async function source(): Promise<void> {
    await screen.reply(screen.request('GET', `/api/supplier-invoices/${INVOICE}`), invoice);
    const lines = screen.request('GET', '/api/receipt-lines');
    expect(lines.request.params.get('state')).toBe('AWAITING_CREDIT_NOTE');
    await screen.reply(lines, pageOf([awaiting]));
    await screen.nameLabels();
  }
  async function openForm(): Promise<void> {
    screen = purchasingScreen(CLERK);
    await screen.open(`/purchasing/credit-notes/new?supplierInvoiceId=${INVOICE}`);
    await source();
  }
  async function openPage(view: SupplierCreditNoteView): Promise<void> {
    screen = purchasingScreen(CLERK);
    await screen.open(`/purchasing/credit-notes/${ID}`);
    await screen.reply(screen.request('GET', URL), view, 3);
    await screen.reply(
      screen.request('GET', `/api/documents/SUPPLIER_CREDIT_NOTE/${ID}/approval`),
      approval({ status: view.status }),
    );
    await screen.reply(screen.request('GET', `${URL}/history`), []);
    await source();
  }

  it('danh sách có số hóa đơn điều chỉnh và nút lập mới', async () => {
    screen = purchasingScreen(CLERK);
    await screen.open('/purchasing/credit-notes');
    await screen.reply(screen.request('GET', '/api/supplier-credit-notes'), pageOf([note()]));
    expect(screen.text('tbody')).toContain('DC1');
    expect(screen.text('tbody')).toContain('Trả hàng');
    expect(linkTo(screen, 'Lập giảm công nợ')).toBe('/purchasing/credit-notes/new');
  });

  it('trả hàng: tích sẵn dòng đang chờ với đúng số đã trả, tiền theo đơn giá hóa đơn', async () => {
    await openForm();
    expect([0, 1].map((row) => input('picked', row).checked)).toEqual([true, false]);
    expect(input('quantity').value).toBe('10');
    expect(cells('amount')[0]!.textContent).toContain('Theo đơn giá: 210.000');
    expect(screen.text('.mep-form-total')).toContain('210.000');
    await screen.type(screen.field('Số hóa đơn điều chỉnh'), 'DC1');
    await screen.type(screen.field('Diễn giải'), 'Trả thép gỉ');
    await screen.click('Lưu nháp');
    const post = screen.request('POST', '/api/supplier-credit-notes');
    expect(post.request.body).toMatchObject({
      kind: 'RETURN',
      supplierInvoiceId: INVOICE,
      invoiceNo: 'DC1',
      lines: [{ supplierInvoiceLineId: 'l1', quantity: '10', amount: null }],
    });
  });

  it('giảm giá: không có số lượng, bắt buộc số tiền; lỗi của lõi về đúng dòng', async () => {
    await openForm();
    await select(screen, 'Loại', 'ALLOWANCE');
    expect(cells('quantity')).toHaveLength(0);
    input('picked', 0).click();
    input('picked', 1).click();
    await screen.settle();
    await screen.type(screen.field('Số hóa đơn điều chỉnh'), 'DC2');
    await screen.type(screen.field('Diễn giải'), 'Giảm giá sơn');
    await screen.click('Lưu nháp');
    expect(screen.pending('/api/supplier-credit-notes')).toHaveLength(0);
    await screen.type(input('amount', 1), '50.000');
    await screen.click('Lưu nháp');
    const post = screen.request('POST', '/api/supplier-credit-notes');
    expect((post.request.body as { lines: object[] }).lines).toEqual([
      { supplierInvoiceLineId: 'l2', quantity: null, amount: '50000' },
    ]);
    await screen.problem(post, 409, 'MEP-PUR-CREDIT-EXCEEDS-INVOICE', [
      { field: 'lines[0].amount', message: 'Vượt phần còn lại' },
    ]);
    expect(cells('amount')[1]!.textContent).toContain('Vượt phần còn lại');
  });

  it('từ đơn mua: một hóa đơn thì mở luôn, bỏ hóa đơn đã bị đảo', async () => {
    screen = purchasingScreen(CLERK);
    await screen.open(`/purchasing/credit-notes/new?purchaseOrderId=${ORDER}`);
    const list = screen.request('GET', '/api/supplier-invoices');
    expect(list.request.params.get('purchaseOrderId')).toBe(ORDER);
    expect(list.request.params.get('kind')).toBe('GOODS');
    expect(list.request.params.get('status')).toBe('POSTED');
    await screen.reply(
      list,
      pageOf([
        { ...invoice, reversalOfId: null, reversedById: null },
        { ...invoice, id: 'x', reversalOfId: null, reversedById: 'y' },
      ]),
    );
    await source();
    expect(screen.text('.mep-facts')).toContain('1C26TAA 125');
  });

  it('không nêu hóa đơn thì tự tìm', async () => {
    screen = purchasingScreen(CLERK);
    await screen.open('/purchasing/credit-notes/new');
    await pick(screen, 'Hóa đơn mua được giảm', '/api/supplier-invoices', [
      { ...invoice, reversalOfId: null, reversedById: null },
    ]);
    await source();
    expect(input('quantity').value).toBe('10');
  });

  it('sửa bản nháp: tiền trùng đơn giá thì để trống để tính lại theo số lượng', async () => {
    await openPage(note());
    expect(screen.text('[data-testid="credit-note-total"]')).toContain('231.000');
    const related = Array.from(screen.root().querySelectorAll('[data-testid="related"] a'));
    expect(related.map((a) => a.getAttribute('href'))).toEqual([
      `/purchasing/orders/${ORDER}`,
      `/purchasing/invoices/${INVOICE}`,
    ]);
    await screen.click('Sửa');
    expect(input('amount').value).toBe('');
    await screen.type(input('quantity'), '8');
    await screen.click('Lưu nháp');
    const put = screen.request('PUT', URL);
    expect(put.request.headers.get('If-Match')).toBe('"3"');
    expect((put.request.body as { lines: object[] }).lines).toEqual([
      { supplierInvoiceLineId: 'l1', quantity: '8', amount: null },
    ]);
  });

  it('đã ghi sổ thì lập phiếu đảo; phiếu đảo không sửa được', async () => {
    await openPage(note({ status: 'POSTED' }));
    screen.notifier.answer = { comment: 'Nhà cung cấp hủy hóa đơn' };
    await screen.click('Lập phiếu đảo');
    expect(screen.request('POST', `${URL}/reverse`).request.body).toEqual({
      docDate: null,
      reason: 'Nhà cung cấp hủy hóa đơn',
    });
    screen.dispose();
    await openPage(note({ reversalOfId: 'goc' }));
    expect(screen.buttons()).not.toContain('Sửa');
    expect(screen.text('.mep-facts')).toContain('Trả hàng (phiếu đảo)');
  });
});
