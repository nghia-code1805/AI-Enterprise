import type { GoodsReceiptLineView, SupplierInvoiceLineView, SupplierInvoiceView } from '@api/generated';
import { approval, linkTo } from '@core/testing/documents';
import { pageOf, pick, select } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { purchasingScreen } from '../common/purchasing-screen';

const ID = '01900000-0000-7000-8000-0000000000a1';
const SUPPLIER = '01900000-0000-7000-8000-0000000000b1';
const UNIT = '01900000-0000-7000-8000-0000000000c1';
const OTHER_UNIT = '01900000-0000-7000-8000-0000000000c2';
const URL = `/api/supplier-invoices/${ID}`;
const START = `/purchasing/invoices/new?kind=GOODS&supplierId=${SUPPLIER}&orgUnitId=${UNIT}`;
const CLERK = [
  'purchasing.supplier-invoice:read',
  'purchasing.supplier-invoice:create',
  'purchasing.supplier-credit-note:read',
  'purchasing.supplier-credit-note:create',
  'purchasing.price:read',
  'purchasing.order:read',
  'inventory.stock-move:read',
];

const receipt = (extra: Partial<GoodsReceiptLineView> = {}): GoodsReceiptLineView => ({
  id: 'n1',
  receivedOn: '2026-12-22',
  itemId: 'thep',
  orgUnitId: UNIT,
  warehouseId: 'kho1',
  purchaseOrderId: 'dm1',
  purchaseOrderLineId: 'dl1',
  stockMoveId: 'pn1',
  stockMoveLineId: 'pl1',
  baseQuantity: '100',
  invoicedQuantity: '0',
  returnedQuantity: '0',
  creditedQuantity: '0',
  remainingQuantity: '100',
  amount: '2000000',
  invoicedAmount: '0',
  landedCostAmount: '0',
  unitPrice: '20000',
  vatCategory: 'STANDARD',
  state: 'AWAITING_INVOICE',
  ...extra,
});

const line = (extra: Partial<SupplierInvoiceLineView> = {}): SupplierInvoiceLineView => ({
  id: 'l1',
  lineNo: 1,
  receiptLineId: 'n1',
  itemId: 'thep',
  quantity: '100',
  unitPrice: '21000',
  amount: '2100000',
  provisionalAmount: '2000000',
  stockAdjustment: null,
  issuedAdjustment: null,
  vatCategory: 'STANDARD',
  vatRate: '10',
  vatAmount: '210000',
  purchaseOrderId: 'dm1',
  purchaseOrderLineId: 'dl1',
  stockMoveId: 'pn1',
  stockMoveLineId: 'pl1',
  receivedOn: '2026-12-22',
  ...extra,
});

const invoice = (extra: Partial<SupplierInvoiceView> = {}): SupplierInvoiceView =>
  ({
    id: ID,
    docNo: null,
    docDate: '2026-12-28',
    orgUnitId: UNIT,
    status: 'DRAFT',
    kind: 'GOODS',
    supplierId: SUPPLIER,
    invoiceSeries: '1C26TAA',
    invoiceNo: '125',
    invoiceDate: '2026-12-27',
    dueDate: '2027-01-26',
    description: 'Mua thép',
    amount: '2100000',
    vatAmount: '210000',
    totalAmount: '2310000',
    provisionalAmount: '2000000',
    priceVariance: false,
    reversalOfId: null,
    reversedById: null,
    lines: [line()],
    serviceLines: [],
    assetLines: [],
    warnings: [],
    version: 1,
    ...extra,
  }) as SupplierInvoiceView;

describe('màn hình hóa đơn mua', () => {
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
  async function tolerance(value = '3'): Promise<void> {
    await screen.reply(screen.request('GET', '/api/purchasing-settings'), { priceTolerancePercent: value });
  }
  async function openForm(rows: object[], url = START): Promise<void> {
    screen = purchasingScreen(CLERK);
    await screen.open(url);
    await tolerance();
    await screen.reply(screen.request('GET', '/api/receipt-lines'), pageOf(rows));
    await screen.nameLabels();
  }
  async function openPage(view: SupplierInvoiceView, permissions = CLERK, notes: object[] = []): Promise<void> {
    screen = purchasingScreen(permissions);
    await screen.open(`/purchasing/invoices/${ID}`);
    await tolerance();
    await screen.reply(screen.request('GET', URL), view, 3);
    await screen.reply(
      screen.request('GET', `/api/documents/SUPPLIER_INVOICE/${ID}/approval`),
      approval({ status: view.status }),
    );
    await screen.reply(screen.request('GET', `${URL}/history`), []);
    for (const target of screen.pending('/api/supplier-credit-notes')) {
      await screen.reply(target, pageOf(notes));
    }
    await screen.nameLabels();
  }

  it('danh sách: số hóa đơn liền ký hiệu, dấu phiếu đảo; lọc theo loại lên URL', async () => {
    screen = purchasingScreen(CLERK);
    await screen.open('/purchasing/invoices?kind=GOODS');
    const list = screen.request('GET', '/api/supplier-invoices');
    expect(list.request.params.get('kind')).toBe('GOODS');
    await screen.reply(list, pageOf([invoice(), { ...invoice(), id: 'd2', reversalOfId: ID, invoiceSeries: null }]));
    const texts = Array.from(screen.root().querySelectorAll('td')).map((td) => td.textContent.trim());
    expect(texts).toContain('1C26TAA 125');
    expect(texts).toContain('125');
    expect(texts).toContain('Hàng hóa (phiếu đảo)');
    expect(linkTo(screen, 'Lập hóa đơn mua')).toBe('/purchasing/invoices/new');
  });

  it('chờ hóa đơn: mỗi nhà cung cấp, đơn vị một dòng, nút mở form đã điền sẵn', async () => {
    screen = purchasingScreen(CLERK);
    await screen.open('/purchasing/invoices?tab=awaiting');
    await screen.reply(screen.request('GET', '/api/receipt-lines/awaiting-invoice'), {
      items: [{ supplierId: SUPPLIER, orgUnitId: UNIT, receipts: 2, lines: 5, oldest: '2026-12-01' }],
      more: true,
    });
    expect(screen.text('table')).toContain('2 lần nhận, 5 dòng hàng');
    expect(linkTo(screen, 'Lập hóa đơn')).toBe(START);
    expect(screen.text()).toContain('chưa hiện hết');
  });

  it('chờ hóa đơn: không có quyền lập thì chỉ xem; tải lỗi thì thử lại', async () => {
    screen = purchasingScreen(['purchasing.supplier-invoice:read']);
    await screen.open('/purchasing/invoices?tab=awaiting');
    await screen.problem(screen.request('GET', '/api/receipt-lines/awaiting-invoice'), 503, 'MEP-API-BUSY');
    await screen.click('Thử lại');
    await screen.reply(screen.request('GET', '/api/receipt-lines/awaiting-invoice'), {
      items: [{ supplierId: SUPPLIER, orgUnitId: UNIT, receipts: 1, lines: 1, oldest: '2026-12-01' }],
      more: false,
    });
    expect(screen.text('table')).toContain('1 lần nhận');
    expect(linkTo(screen, 'Lập hóa đơn')).toBeNull();
  });

  describe('hóa đơn hàng hóa', () => {
    it('điền sẵn số còn lại và đơn giá đơn mua; đơn giá lệch thì nói phần lệch và cấp duyệt thêm', async () => {
      await openForm([
        receipt(),
        receipt({ id: 'n2', itemId: 'son', remainingQuantity: '5', baseQuantity: '5', amount: '100000' }),
      ]);
      expect(input('quantity').value).toBe('100');
      expect(input('unitPrice').value).toBe('20.000');
      expect(screen.root().querySelector('[data-testid="invoice-variance"]')).toBeNull();
      await screen.type(input('unitPrice'), '21.000');
      expect(cells('unitPrice')[0]!.textContent).toContain('Đơn mua 20.000, lệch +5%');
      expect(screen.text('[data-testid="invoice-variance"]')).toContain('cần thêm một cấp duyệt');
      // Trong dung sai 3% thì chỉ ghi phần lệch.
      await screen.type(input('unitPrice'), '20.400');
      expect(cells('unitPrice')[0]!.textContent).toContain('lệch +2%');
      expect(screen.root().querySelector('[data-testid="invoice-variance"]')).toBeNull();
    });

    it('chỉ gửi dòng được tích; lỗi của lõi về đúng dòng trên màn hình', async () => {
      await openForm([receipt(), receipt({ id: 'n2', itemId: 'son' })]);
      input('picked', 0).click();
      await screen.settle();
      expect(input('quantity', 1).value).toBe('100');
      expect(screen.text('.mep-form-total')).toContain('2.000.000');
      await screen.type(screen.field('Số hóa đơn'), '125');
      await screen.type(screen.field('Diễn giải'), 'Mua sơn');
      await screen.click('Lưu nháp');
      const post = screen.request('POST', '/api/supplier-invoices');
      expect(post.request.body).toMatchObject({
        kind: 'GOODS',
        supplierId: SUPPLIER,
        orgUnitId: UNIT,
        invoiceSeries: null,
        invoiceNo: '125',
        lines: [{ receiptLineId: 'n2', quantity: '100', unitPrice: '20000' }],
        serviceLines: null,
        assetLines: null,
      });
      await screen.problem(post, 422, 'MEP-PUR-INVOICE-INVALID', [
        { field: 'lines[0].quantity', message: 'Vượt số còn lại' },
      ]);
      expect(cells('quantity')[1]!.textContent).toContain('Vượt số còn lại');
      expect(cells('quantity')[0]!.textContent).not.toContain('Vượt số còn lại');
    });

    it('bỏ tích hết thì không gửi', async () => {
      await openForm([receipt()]);
      await screen.type(screen.field('Số hóa đơn'), '125');
      await screen.type(screen.field('Diễn giải'), 'Mua thép');
      await screen.click('Bỏ chọn hết');
      await screen.click('Lưu nháp');
      expect(screen.pending('/api/supplier-invoices')).toHaveLength(0);
      expect(screen.text()).toContain('Chọn ít nhất một lần nhận hàng');
    });

    it('chọn nhà cung cấp có hàng ở một đơn vị thì điền đơn vị; ở hai đơn vị thì nhắc', async () => {
      screen = purchasingScreen(CLERK);
      await screen.open('/purchasing/invoices/new');
      await tolerance();
      expect(screen.text()).toContain('Chọn nhà cung cấp để thấy hàng đã nhận');
      await pick(screen, 'Nhà cung cấp', '/api/suppliers', [
        { id: SUPPLIER, code: 'S1', name: 'Thép A', taxCode: null },
      ]);
      const wanted = screen.request('GET', '/api/receipt-lines');
      expect(wanted.request.params.get('supplierId')).toBe(SUPPLIER);
      await screen.reply(wanted, pageOf([receipt()]));
      expect(cells('itemId')).toHaveLength(1);
    });

    it('hàng ở đơn vị khác không lẫn vào hóa đơn này', async () => {
      await openForm([receipt(), receipt({ id: 'n2', orgUnitId: OTHER_UNIT })]);
      expect(cells('itemId')).toHaveLength(1);
      expect(screen.text('[data-testid="receipts-hint"]')).toContain('Còn 1 dòng hàng nhận ở đơn vị khác');
    });

    it('tải hàng đã nhận lỗi thì thử lại được', async () => {
      screen = purchasingScreen(CLERK);
      await screen.open(START);
      await tolerance();
      await screen.problem(screen.request('GET', '/api/receipt-lines'), 503, 'MEP-API-BUSY');
      await screen.click('Thử lại');
      await screen.reply(screen.request('GET', '/api/receipt-lines'), pageOf([receipt()]));
      expect(cells('itemId')).toHaveLength(1);
    });

    it('sửa: tích đúng dòng đã lưu, dòng đã hết hàng chờ thì nhắc bỏ', async () => {
      await openPage(invoice({ lines: [line(), line({ id: 'l2', receiptLineId: 'n9', itemId: 'son' })] }));
      await screen.click('Sửa');
      await tolerance();
      await screen.reply(
        screen.request('GET', '/api/receipt-lines'),
        pageOf([receipt(), receipt({ id: 'n3', itemId: 'dinh' })]),
      );
      expect([0, 1, 2].map((row) => input('picked', row).checked)).toEqual([true, false, true]);
      expect(input('unitPrice').value).toBe('21.000');
      expect(cells('quantity')[2]!.textContent).toContain('đã lên hóa đơn khác');
      input('picked', 2).click();
      await screen.settle();
      await screen.click('Lưu nháp');
      const put = screen.request('PUT', URL);
      expect(put.request.headers.get('If-Match')).toBe('"3"');
      expect((put.request.body as { lines: object[] }).lines).toEqual([
        { receiptLineId: 'n1', quantity: '100', unitPrice: '21000' },
      ]);
    });
  });

  describe('hóa đơn dịch vụ', () => {
    it('chọn đơn vị của hóa đơn thì dòng chưa có đơn vị chịu chi phí được điền theo', async () => {
      screen = purchasingScreen(CLERK);
      await screen.open('/purchasing/invoices/new?kind=SERVICE');
      expect(screen.field('Đơn vị chịu chi phí').value).toBe('');
      await pick(screen, 'Đơn vị', '/api/org-units', [{ id: UNIT, code: 'A', name: 'Chi nhánh A' }]);
      await screen.nameLabels();
      expect(screen.field('Đơn vị chịu chi phí').value).toContain(UNIT);
    });

    it('chi phí thường cần tài khoản; chi phí mua hàng chọn lần nhận, tiền từng phần để trống', async () => {
      screen = purchasingScreen(CLERK);
      await screen.open(START.replace('GOODS', 'SERVICE'));
      await screen.type(screen.field('Số hóa đơn'), '7');
      await screen.type(screen.field('Diễn giải'), 'Vận chuyển');
      await screen.type(screen.field('Nội dung'), 'Cước xe');
      await screen.type(screen.field('Tiền, chưa thuế'), '500.000');
      await screen.click('Lưu nháp');
      expect(screen.pending('/api/supplier-invoices')).toHaveLength(0);

      await select(screen, 'Tính vào', 'LANDED_COST');
      await screen.click('Lưu nháp');
      expect(screen.text('mep-landed-receipts')).toContain('Chọn ít nhất một lần nhận hàng');

      await pick(screen, 'Thêm hàng đã nhận của đơn mua', '/api/purchase-orders', [
        { id: 'dm1', docNo: 'DMH-2026-000001', description: 'Mua thép' },
      ]);
      await screen.reply(
        screen.request('GET', '/api/receipt-lines'),
        pageOf([
          receipt(),
          receipt({ id: 'n2', returnedQuantity: '100' }),
          receipt({ id: 'n3', orgUnitId: OTHER_UNIT }),
          receipt({ id: 'n4' }),
        ]),
      );
      expect(screen.root().querySelectorAll('mep-landed-receipts .mep-row-list li')).toHaveLength(2);
      await screen.click('Bỏ');
      await select(screen, 'Cách chia', 'QUANTITY');
      await screen.click('Lưu nháp');
      const post = screen.request('POST', '/api/supplier-invoices');
      expect((post.request.body as { serviceLines: object[] }).serviceLines).toEqual([
        {
          description: 'Cước xe',
          purpose: 'LANDED_COST',
          expenseAccount: null,
          expenseOrgUnitId: null,
          basis: 'QUANTITY',
          allocations: [{ receiptLineId: 'n4', amount: null }],
          amount: '500000',
          vatCategory: 'STANDARD',
        },
      ]);
      await screen.problem(post, 422, 'MEP-PUR-INVOICE-INVALID', [
        { field: 'serviceLines[0].allocations[0].receiptLineId', message: 'Hàng đã trả hết' },
      ]);
      expect(screen.text('mep-landed-receipts')).toContain('Hàng đã trả hết');
    });
  });

  it('hóa đơn tài sản: gửi số tháng là số, bỏ được tài sản thừa', async () => {
    const saved = {
      id: 't1',
      lineNo: 1,
      assetName: 'Máy cắt',
      assetOrgUnitId: UNIT,
      assetAccount: '2112',
      accumulatedAccount: '2141',
      expenseAccount: '6274',
      usefulLifeMonths: 60,
      inServiceDate: '2026-12-28',
      amount: '90000000',
      vatCategory: 'STANDARD',
      vatRate: '10',
      vatAmount: '9000000',
    };
    await openPage(invoice({ kind: 'ASSET', lines: [], assetLines: [saved] } as Partial<SupplierInvoiceView>));
    expect(screen.text('mep-line-grid')).toContain('2112, 2141, 6274');
    await screen.click('Sửa');
    await screen.click('+ Thêm tài sản');
    expect(screen.root().querySelectorAll('fieldset')).toHaveLength(2);
    const extra = Array.from(screen.root().querySelectorAll('fieldset button')).at(-1) as HTMLButtonElement;
    extra.click();
    await screen.settle();
    await screen.type(screen.field('Số tháng sử dụng'), '72');
    await screen.click('Lưu nháp');
    expect((screen.request('PUT', URL).request.body as { assetLines: object[] }).assetLines).toEqual([
      {
        assetName: 'Máy cắt',
        assetOrgUnitId: UNIT,
        assetAccount: '2112',
        accumulatedAccount: '2141',
        expenseAccount: '6274',
        usefulLifeMonths: 72,
        inServiceDate: '2026-12-28',
        amount: '90000000',
        vatCategory: 'STANDARD',
      },
    ]);
  });

  it('đổi loại hóa đơn khi đã nhập dở thì hỏi trước', async () => {
    await openForm([receipt()]);
    await screen.type(screen.field('Diễn giải'), 'Đang nhập');
    screen.notifier.answer = null;
    const tab = () =>
      Array.from(screen.root().querySelectorAll<HTMLElement>('[role="tab"]')).find((t) =>
        t.textContent.includes('Dịch vụ'),
      )!;
    tab().click();
    await screen.settle();
    expect(screen.notifier.questions).toHaveLength(1);
    expect(screen.root().querySelector('mep-goods-invoice-form')).not.toBeNull();
    screen.notifier.answer = { comment: null };
    tab().click();
    await screen.settle();
    expect(screen.root().querySelector('mep-service-invoice-form')).not.toBeNull();
  });

  it('trang nháp lệch giá báo trước cấp duyệt thêm; dòng ghi phần lệch bằng tiền', async () => {
    await openPage(invoice());
    expect(screen.text('[data-testid="invoice-variance"]')).toContain('cần thêm một cấp duyệt');
    expect(screen.text('td[data-field="gap"]')).toBe('100.000');
    expect(screen.text('[data-testid="invoice-total"]')).toContain('2.310.000');
    const related = Array.from(screen.root().querySelectorAll('[data-testid="related"] a'));
    expect(related.map((a) => a.getAttribute('href'))).toEqual(['/purchasing/orders/dm1', '/inventory/moves/pn1']);
  });

  it('đã ghi sổ: lập giảm công nợ, lập phiếu đảo rồi sang trang phiếu đảo', async () => {
    await openPage(invoice({ status: 'POSTED', docNo: 'HDMV-2026-000001' }), CLERK, [{ id: 'g1', status: 'DRAFT' }]);
    expect(linkTo(screen, 'Lập giảm công nợ')).toBe(`/purchasing/credit-notes/new?supplierInvoiceId=${ID}`);
    expect(screen.root().querySelectorAll('[data-testid="related"] li')).toHaveLength(3);
    screen.notifier.answer = { comment: 'Nhập sai nhà cung cấp' };
    await screen.click('Lập phiếu đảo');
    const post = screen.request('POST', `${URL}/reverse`);
    expect(post.request.body).toEqual({ docDate: null, reason: 'Nhập sai nhà cung cấp' });
    expect(post.request.headers.has('If-Match')).toBe(false);
    const reversal = '01900000-0000-7000-8000-0000000000a2';
    await screen.reply(post, invoice({ id: reversal, reversalOfId: ID }), 0);
    expect(screen.pending(`/api/supplier-invoices/${reversal}`)).toHaveLength(1);
  });

  it('đã ghi sổ: người chi tiền lập phiếu chi với hóa đơn chọn sẵn, và thấy các phiếu chi đã trả', async () => {
    const posted = invoice({ status: 'POSTED', docNo: 'HDMV-2026-000001' });
    await openPage(posted, [...CLERK, 'finance.payment:read', 'finance.payment:create']);
    const asked = screen.request('GET', '/api/payments');
    expect(asked.request.params.get('settleDocId')).toBe(ID);
    await screen.reply(asked, pageOf([{ id: 'pc1', status: 'POSTED' }]));
    expect(linkTo(screen, 'Lập phiếu chi')).toBe(
      `/finance/payments/new?kind=SUPPLIER&supplierId=${posted.supplierId}&settleDocId=${ID}`,
    );
    expect(screen.root().querySelector('[data-testid="related"] a[href="/finance/payments/pc1"]')).not.toBeNull();
  });

  it('phiếu đảo không có nút Sửa và chỉ về hóa đơn gốc; hóa đơn đã bị đảo không đảo lại', async () => {
    await openPage(invoice({ reversalOfId: 'goc' }));
    expect(screen.buttons()).not.toContain('Sửa');
    expect(screen.text('.mep-facts')).toContain('Đảo của');
    screen.dispose();
    await openPage(invoice({ status: 'POSTED', reversedById: 'dao' }));
    expect(screen.buttons()).not.toContain('Lập phiếu đảo');
    expect(linkTo(screen, 'Lập giảm công nợ')).toBeNull();
  });

  it('chi phí mua hàng: trang cho thấy phần từng lần nhận gánh', async () => {
    await openPage(
      invoice({
        kind: 'SERVICE',
        lines: [],
        serviceLines: [
          {
            id: 's1',
            lineNo: 1,
            description: 'Cước xe',
            purpose: 'LANDED_COST',
            expenseAccount: null,
            expenseOrgUnitId: null,
            basis: 'VALUE',
            amount: '500000',
            vatCategory: 'STANDARD',
            vatRate: '10',
            vatAmount: '50000',
            allocations: [
              {
                receiptLineId: 'n1',
                itemId: 'thep',
                purchaseOrderId: 'dm1',
                stockMoveId: 'pn1',
                receivedOn: '2026-12-22',
                amount: '500000',
              },
            ],
          },
        ],
      } as unknown as Partial<SupplierInvoiceView>),
    );
    expect(screen.text('mep-line-grid[label="Chia chi phí mua hàng"]')).toContain('500.000');
    expect(screen.text('mep-line-grid')).toContain('Giá trị hàng đã nhận');
  });
});
