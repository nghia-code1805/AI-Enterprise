import type { GoodsReceiptLineView, PurchaseOrderLineView, PurchaseOrderView } from '@api/generated';
import { approval, itemUnits, linkTo } from '@core/testing/documents';
import { itemByCode, pageOf, pasteRows, pick } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { purchasingScreen } from '../common/purchasing-screen';
import { lineAmount, totalAmount } from './order-amounts';

const ID = '01900000-0000-7000-8000-000000000002';
const REQUISITION = '01900000-0000-7000-8000-000000000001';
const URL = `/api/purchase-orders/${ID}`;
const BUYER = [
  'purchasing.order:read',
  'purchasing.order:create',
  'purchasing.order:cancel',
  'purchasing.price:read',
  'purchasing.requisition:read',
  'purchasing.supplier-invoice:read',
  'purchasing.supplier-credit-note:read',
  'inventory.stock-move:read',
  'inventory.stock-move:create',
];

const line = (extra: Partial<PurchaseOrderLineView> = {}): PurchaseOrderLineView => ({
  id: 'l1',
  lineNo: 1,
  itemId: 'thep',
  uomId: 'kg',
  quantity: '1000',
  baseQuantity: '1000',
  unitPrice: '20000',
  discountAmount: '0',
  amount: '20000000',
  vatCategory: 'STANDARD',
  vatRate: '10',
  vatAmount: '2000000',
  expectedDate: null,
  receivedQuantity: '0',
  rejectedQuantity: '0',
  ...extra,
});

const order = (extra: Partial<PurchaseOrderView> = {}): PurchaseOrderView => ({
  id: ID,
  docNo: null,
  docDate: '2026-12-20',
  orgUnitId: 'cn-a',
  status: 'DRAFT',
  supplierId: 'ncc',
  warehouseId: 'kho1',
  requisitionId: null,
  rfqId: null,
  openingRef: null,
  description: 'Mua thép',
  amount: '20000000',
  vatAmount: '2000000',
  totalAmount: '22000000',
  receiptProgress: 'NONE',
  closedAt: null,
  closedBy: null,
  closeReason: null,
  lines: [line()],
  version: 1,
  ...extra,
});
const APPROVED = { status: 'APPROVED', docNo: 'DMH-2026-000001' } as const;

const receipt = (extra: Partial<GoodsReceiptLineView> = {}) => ({
  id: 'n1',
  receivedOn: '2026-12-22',
  itemId: 'thep',
  baseQuantity: '800',
  returnedQuantity: '10',
  invoicedQuantity: '800',
  creditedQuantity: '0',
  state: 'AWAITING_CREDIT_NOTE',
  stockMoveId: 'pn1',
  ...extra,
});

describe('tiền hàng của đơn mua', () => {
  it.each([
    [{ quantity: '3', unitPrice: '1500.5', discountAmount: '1' }, '4501'],
    [{ quantity: '1000', unitPrice: '20000', discountAmount: null }, '20000000'],
    [{ quantity: '1000', unitPrice: null }, null],
    [{ quantity: 'abc', unitPrice: '1' }, null],
  ])('%j → %s', (input, expected) => {
    expect(lineAmount(input)).toBe(expected);
  });

  it('cộng các dòng đã đủ số', () => {
    expect(
      totalAmount([{ quantity: '2', unitPrice: '100' }, { quantity: '1' }, { quantity: '1', unitPrice: '5' }]),
    ).toBe('205');
  });
});

describe('màn hình đơn mua', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  interface Around {
    receipts?: object[];
    moves?: object[];
    invoices?: object[];
    notes?: object[];
  }
  async function around({ receipts = [], moves = [], invoices = [], notes = [] }: Around = {}): Promise<void> {
    for (const [path, rows] of [
      ['/api/receipt-lines', receipts],
      ['/api/stock-moves', moves],
      ['/api/supplier-invoices', invoices],
      ['/api/supplier-credit-notes', notes],
    ] as const) {
      for (const target of screen.pending(path)) {
        await screen.reply(target, pageOf(rows));
      }
    }
    await screen.nameLabels();
  }
  async function openPage(view: PurchaseOrderView, permissions = BUYER, data: Around = {}, query = ''): Promise<void> {
    screen = purchasingScreen(permissions);
    await screen.open(`/purchasing/orders/${ID}${query}`);
    await screen.reply(screen.request('GET', URL), view, 3);
    await screen.reply(
      screen.request('GET', `/api/documents/PURCHASE_ORDER/${ID}/approval`),
      approval({ status: view.status }),
    );
    await screen.reply(screen.request('GET', `${URL}/history`), []);
    await around(data);
  }

  it('danh sách: đơn đã đóng ghi "Đã đóng"; thiếu quyền giá thì không có cột tổng tiền', async () => {
    screen = purchasingScreen(BUYER.filter((code) => code !== 'purchasing.price:read'));
    await screen.open('/purchasing/orders?awaitingReceipt=true');
    const list = screen.request('GET', '/api/purchase-orders');
    expect(list.request.params.get('awaitingReceipt')).toBe('true');
    await screen.reply(
      list,
      pageOf([
        { ...order(APPROVED), receiptProgress: 'PARTIAL', closed: true },
        { ...order(APPROVED), id: 'd2', receiptProgress: 'PARTIAL', closed: false },
      ]),
    );
    const cells = Array.from(screen.root().querySelectorAll('td')).map((td) => td.textContent.trim());
    expect(cells).toContain('Đã đóng');
    expect(cells).toContain('Nhận một phần');
    expect(screen.text('thead')).not.toContain('Tổng tiền');
  });

  describe('lập từ đề nghị mua', () => {
    it('chỉ hỏi nhà cung cấp, kho, ngày; gọi from-requisition rồi mở đơn ở chế độ sửa', async () => {
      screen = purchasingScreen(BUYER);
      await screen.open(`/purchasing/orders/new?requisitionId=${REQUISITION}`);
      await screen.reply(screen.request('GET', `/api/requisitions/${REQUISITION}`), {
        id: REQUISITION,
        docNo: 'DNM-2026-000001',
        docDate: '2026-12-20',
        orgUnitId: 'cn-a',
        status: 'APPROVED',
        description: 'Thép cho tháng 1',
        purchaseOrderId: null,
        lines: [
          { id: 'x', lineNo: 1, itemId: 'thep', uomId: 'kg', quantity: '1000', needDate: '2027-01-05', note: null },
        ],
        version: 2,
      });
      await screen.nameLabels();
      expect(screen.text('h1')).toBe('Lập đơn mua theo DNM-2026-000001');
      expect(screen.buttons()).not.toContain('+ Thêm dòng');
      await pick(screen, 'Nhà cung cấp', '/api/suppliers', [{ id: 'ncc', code: 'NCC', name: 'Thép A', taxCode: null }]);
      await pick(screen, 'Kho nhận', '/api/warehouses', [{ id: 'kho1', code: 'K1', name: 'Kho tổng' }]);
      await screen.type(screen.field('Ngày đơn'), '21/12/2026');
      await screen.click('Lập đơn và điền giá');
      const post = screen.request('POST', '/api/purchase-orders/from-requisition');
      expect(post.request.body).toMatchObject({
        requisitionId: REQUISITION,
        supplierId: 'ncc',
        warehouseId: 'kho1',
        orgUnitId: 'cn-a',
        description: 'Thép cho tháng 1',
      });
      expect(post.request.body).not.toHaveProperty('lines');
      const created = order({ requisitionId: REQUISITION, lines: [line({ unitPrice: '0', amount: '0' })] });
      await screen.reply(post, created, 1, 201);
      await screen.reply(screen.request('GET', URL), created, 1);
      expect(screen.buttons()).toContain('Lưu nháp');
      const price = screen.root().querySelector<HTMLInputElement>('td[data-field="unitPrice"] input');
      expect(price?.value).toBe('');
      await itemUnits(screen, 'thep');
      await screen.click('Lưu nháp');
      expect(screen.pending(URL).filter(({ request }) => request.method === 'PUT')).toHaveLength(0);
    });

    it('mã đề nghị mua lạ trên địa chỉ trang thì là lập từ trống', async () => {
      screen = purchasingScreen(BUYER);
      await screen.open('/purchasing/orders/new?requisitionId=../x');
      expect(screen.text('h1')).toBe('Lập đơn mua');
      expect(screen.buttons()).toContain('+ Thêm dòng');
    });
  });

  it('dán từ Excel: đơn giá và chiết khấu vào đúng cột', async () => {
    screen = purchasingScreen(BUYER);
    await screen.open('/purchasing/orders/new');
    await pasteRows(screen, 'THEP\tCái\t10\t20.000,5\t1.000', [itemByCode('THEP')]);
    await screen.click('Thêm 1 dòng');
    const value = (field: string) =>
      screen.root().querySelector<HTMLInputElement>(`td[data-row="0"][data-field="${field}"] input`)?.value;
    expect(value('quantity')).toBe('10');
    expect(value('unitPrice')).toBe('20.000,5');
    expect(value('discountAmount')).toBe('1.000');
  });

  it('sửa bản nháp: tính tiền hàng, chiết khấu trống gửi null', async () => {
    await openPage(order());
    await screen.click('Sửa');
    await itemUnits(screen, 'thep');
    await screen.type(screen.root().querySelector<HTMLInputElement>('td[data-field="unitPrice"] input')!, '21.000');
    expect(screen.text('.mep-form-total')).toContain('21.000.000');
    await screen.click('Lưu nháp');
    const put = screen.request('PUT', URL);
    expect(put.request.headers.get('If-Match')).toBe('"3"');
    expect((put.request.body as { lines: object[] }).lines).toEqual([
      { itemId: 'thep', uomId: 'kg', quantity: '1000', unitPrice: '21000', discountAmount: null, expectedDate: null },
    ]);
  });

  it('không có quyền xem giá thì không có nút Sửa, không có cột tiền', async () => {
    const noPrice = { unitPrice: null, discountAmount: null, amount: null, vatAmount: null };
    await openPage(
      order({
        amount: null,
        vatAmount: null,
        totalAmount: null,
        lines: [line(noPrice)],
      }),
      BUYER.filter((code) => code !== 'purchasing.price:read'),
    );
    expect(screen.buttons()).not.toContain('Sửa');
    expect(screen.text('thead')).not.toContain('Đơn giá');
    expect(screen.text()).toContain('không có quyền xem giá mua');
  });

  it('nháp còn dòng giá 0 thì nhắc; nháp không gọi các lần nhận hàng', async () => {
    screen = purchasingScreen(BUYER);
    await screen.open(`/purchasing/orders/${ID}`);
    await screen.reply(screen.request('GET', URL), order({ lines: [line({ unitPrice: '0' })] }), 3);
    expect(screen.text('[data-testid="order-unpriced"]')).toContain('Có 1 dòng đơn giá 0');
    expect(screen.pending('/api/receipt-lines')).toHaveLength(0);
    expect(screen.pending('/api/stock-moves')).toHaveLength(0);
  });

  it('đang nhận: thanh tiến độ, bước còn thiếu, ba nút việc kho, chứng từ liên quan', async () => {
    await openPage(
      order({
        ...APPROVED,
        requisitionId: REQUISITION,
        receiptProgress: 'PARTIAL',
        lines: [line({ receivedQuantity: '780', rejectedQuantity: '20' })],
      }),
      BUYER,
      {
        receipts: [receipt()],
        moves: [
          { id: 'pn1', status: 'POSTED', direction: 'RECEIPT' },
          { id: 'px1', status: 'DRAFT', direction: 'ISSUE' },
        ],
        invoices: [{ id: 'hd1', status: 'APPROVED' }],
        notes: [{ id: 'gcn1', status: 'DRAFT' }],
      },
    );
    expect(screen.text('td[data-field="receivedQuantity"]')).toContain('800 / 1.000');
    expect(screen.root().querySelector('progress')?.getAttribute('value')).toBe('800');
    expect(screen.text()).toContain('Đã trả 10, chờ hóa đơn điều chỉnh cho 10');
    expect(linkTo(screen, 'Lập giảm công nợ')).toBeNull();
    const move = `/inventory/moves/new?sourceDocType=PURCHASE_ORDER&sourceDocId=${ID}&moveType=`;
    expect(linkTo(screen, 'Lập phiếu nhập')).toBe(`${move}PURCHASE`);
    expect(linkTo(screen, 'Trả hàng')).toBe(`${move}PURCHASE_RETURN`);
    expect(screen.buttons()).toContain('Đóng đơn');
    expect(screen.text('.mep-page-actions')).toMatch(/Lập phiếu nhập.*Trả hàng.*Đóng đơn/);
    expect(screen.root().querySelector('h1 + mep-document-status')).not.toBeNull();
    const related = Array.from(screen.root().querySelectorAll('[data-testid="related"] li'));
    expect(related).toHaveLength(5);
    expect(related[0]?.querySelector('a')?.getAttribute('href')).toBe(`/purchasing/requisitions/${REQUISITION}`);
    expect(related[1]?.querySelector('a')?.getAttribute('href')).toBe('/inventory/moves/pn1');
    expect(related[4]?.querySelector('a')?.getAttribute('href')).toBe('/purchasing/credit-notes/gcn1');
  });

  it('kế toán: lập hóa đơn cho phần chưa có, lập giảm công nợ cho phần đã trả', async () => {
    await openPage(
      order(APPROVED),
      [...BUYER, 'purchasing.supplier-invoice:create', 'purchasing.supplier-credit-note:create'],
      { receipts: [receipt(), receipt({ id: 'n2', state: 'AWAITING_INVOICE', invoicedQuantity: '0' })] },
    );
    expect(linkTo(screen, 'Lập hóa đơn')).toBe('/purchasing/invoices/new?kind=GOODS&supplierId=ncc&orgUnitId=cn-a');
    expect(linkTo(screen, 'Lập giảm công nợ')).toBe(`/purchasing/credit-notes/new?purchaseOrderId=${ID}`);
    expect(screen.text()).toContain('Chờ hóa đơn cho 790');
  });

  it('nhận đủ thì hết "Lập phiếu nhập" và "Đóng đơn", vẫn trả hàng được', async () => {
    await openPage(
      order({ ...APPROVED, receiptProgress: 'FULL', lines: [line({ receivedQuantity: '1000' })] }),
      BUYER,
      { receipts: [receipt({ returnedQuantity: '0', state: null })] },
    );
    expect(linkTo(screen, 'Lập phiếu nhập')).toBeNull();
    expect(linkTo(screen, 'Trả hàng')).not.toBeNull();
    expect(screen.buttons()).not.toContain('Đóng đơn');
    expect(screen.text()).toContain('Đủ chứng từ');
  });

  it('phiếu kho đổi thì tải lại chứng từ liên quan; tải lỗi thì mời thử lại', async () => {
    await openPage(order(APPROVED));
    screen.change('inv.stock_move', ['pn1']);
    await new Promise((resolve) => setTimeout(resolve, 320));
    await screen.settle();
    await screen.problem(screen.request('GET', '/api/stock-moves'), 503, 'MEP-API-BUSY');
    expect(screen.text()).toContain('Chưa tải được các lần nhận hàng và chứng từ liên quan');
    await screen.click('Thử lại');
    await around({ moves: [{ id: 'pn1', status: 'POSTED', direction: 'RECEIPT' }] });
    expect(screen.root().querySelectorAll('[data-testid="related"] li')).toHaveLength(1);
  });

  it('đóng đơn gửi lý do kèm If-Match', async () => {
    await openPage(order(APPROVED));
    screen.notifier.answer = { comment: 'Nhà cung cấp hết hàng' };
    await screen.click('Đóng đơn');
    const post = screen.request('POST', `${URL}/close`);
    expect(post.request.body).toEqual({ reason: 'Nhà cung cấp hết hàng' });
    expect(post.request.headers.get('If-Match')).toBe('"3"');
  });

  it('tải bản in của đơn mua, cả khi không xem được giá', async () => {
    await openPage(order(APPROVED), ['purchasing.order:read']);
    await screen.click('Tải bản in');
    expect(screen.request('GET', `${URL}/pdf`).request.responseType).toBe('arraybuffer');
  });
});
