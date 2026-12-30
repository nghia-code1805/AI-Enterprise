import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import type { DocumentApproval, SalesOrderLineView, SalesOrderSummaryView, SalesOrderView } from '@api/generated';
import { IDEMPOTENCY_KEY } from '@core/http';
import { MfaGate } from '@core/session';
import { linkTo } from '@core/testing/documents';
import { itemByCode, pasteRows } from '@core/testing/forms';
import { ME, Screen } from '@core/testing/screen';
import { lastYear, recentRange } from '@shared/dates';
import { provideMepUi } from '@ui';
import { SALES_ROUTES } from '../sales.routes';

const ORDER = '/api/sales-orders/d1';
const APPROVAL = '/api/documents/SALES_ORDER/d1/approval';
const SELLER = ['sales.order:read', 'sales.order:create', 'sales.price-list:read'];
const MANAGER = ['sales.order:read', 'sales.order:approve', 'sales.order:cancel'];

const line = (extra: Partial<SalesOrderLineView> = {}): SalesOrderLineView => ({
  id: 'l1',
  lineNo: 1,
  itemId: 'ghe',
  uomId: 'cai',
  quantity: '10',
  baseQuantity: '10',
  unitPrice: '100000',
  discountPercent: '0',
  amount: '1000000',
  vatCategory: 'STANDARD',
  vatRate: '10',
  vatAmount: '100000',
  reservedQuantity: '0',
  deliveredQuantity: '0',
  invoicedQuantity: '0',
  ...extra,
});

const order = (extra: Partial<SalesOrderView> = {}): SalesOrderView => ({
  id: 'd1',
  docNo: null,
  docDate: '2026-12-20',
  orgUnitId: 'cn-a',
  status: 'DRAFT',
  customerId: 'k1',
  warehouseId: 'kho1',
  quotationId: null,
  openingRef: null,
  deliveryDate: null,
  description: 'Bán ghế',
  amount: '1000000',
  vatAmount: '100000',
  totalAmount: '1100000',
  exceptionReason: null,
  creditLimit: null,
  creditExposure: null,
  closedAt: null,
  closedBy: null,
  closeReason: null,
  deliveryProgress: 'NONE',
  lines: [line()],
  version: 1,
  ...extra,
});

const summary = (extra: Partial<SalesOrderSummaryView> = {}): SalesOrderSummaryView => ({
  id: 'd1',
  docNo: null,
  docDate: '2026-12-20',
  orgUnitId: 'cn-a',
  status: 'DRAFT',
  customerId: 'k1',
  warehouseId: 'kho1',
  openingRef: null,
  description: 'Bán ghế',
  totalAmount: '1100000',
  exceptionReason: null,
  closed: false,
  deliveryProgress: 'NONE',
  version: 1,
  ...extra,
});

const approval = (extra: Partial<DocumentApproval> = {}): DocumentApproval => ({
  status: 'PENDING_APPROVAL',
  createdBy: 'u-khac',
  submittedBy: 'u-khac',
  submittedAt: '2026-12-28T01:00:00Z',
  currentLevel: 1,
  totalLevels: 1,
  levelRoleName: 'Trưởng phòng kinh doanh',
  canApprove: true,
  canReturn: true,
  blockedReason: null,
  exceptionAllowed: false,
  mfaRequired: false,
  ...extra,
});

const pageOf = (items: unknown[]) => ({
  items,
  page: 0,
  size: 20,
  totalItems: items.length,
  totalPages: items.length === 0 ? 0 : 1,
});

describe('màn hình đơn bán', () => {
  let screen: Screen;
  const mfa = { ensure: vi.fn(() => Promise.resolve(true)), require: vi.fn(() => Promise.resolve(true)) };

  function start(permissions: readonly string[]): void {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    vi.clearAllMocks();
    mfa.require.mockResolvedValue(true);
    screen = new Screen([{ path: 'sales', children: SALES_ROUTES }], permissions, [
      provideMepUi(),
      { provide: MfaGate, useValue: mfa },
    ]);
  }

  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  /** Mở trang của đơn: bản ghi, rồi trạng thái duyệt và lịch sử. */
  async function openOrder(view: SalesOrderView, state = approval(), version = 3): Promise<void> {
    await screen.open('/sales/orders/d1');
    await screen.reply(screen.request('GET', ORDER), view, version);
    await desk(view, state);
  }
  async function desk(view: SalesOrderView, state = approval()): Promise<void> {
    await screen.reply(screen.request('GET', APPROVAL), { ...state, status: view.status });
    await screen.reply(screen.request('GET', `${ORDER}/history`), []);
    await screen.nameLabels();
  }

  describe('danh sách', () => {
    beforeEach(() => start(SELLER));

    it('mở ra theo khoảng ngày mặc định; bản nháp hiện "Chưa có số" và vẫn mở được', async () => {
      await screen.open('/sales/orders');
      const list = screen.request('GET', '/api/sales-orders');
      const { from, to } = recentRange();
      expect(list.request.params.get('from')).toBe(from);
      expect(list.request.params.get('to')).toBe(to);
      expect(list.request.params.get('sort')).toBe('docDate,desc');
      await screen.reply(list, pageOf([summary()]));
      const link = screen.root().querySelector('tbody a');
      expect(link?.textContent).toBe('Chưa có số');
      expect(link?.getAttribute('href')).toBe('/sales/orders/d1');
      expect(screen.text()).not.toContain('Bỏ lọc');
    });

    it('giá trị lạ trên địa chỉ trang bị bỏ, không gửi sang lõi', async () => {
      await screen.open('/sales/orders?from=2026-02-31&status=LA&customerId=1%27%20or&q=ghe');
      const { params } = screen.request('GET', '/api/sales-orders').request;
      expect(params.get('from')).toBe(recentRange().from);
      expect(params.has('status')).toBe(false);
      expect(params.has('customerId')).toBe(false);
      expect(params.get('q')).toBe('ghe');
    });

    it('không thấy thì mời tìm trong 12 tháng, giữ chữ đang tìm; tìm rộng rồi thì thôi mời', async () => {
      await screen.open('/sales/orders?q=DBH');
      await screen.reply(screen.request('GET', '/api/sales-orders'), pageOf([]));
      await screen.click('Tìm trong 12 tháng gần đây');
      const wide = screen.request('GET', '/api/sales-orders');
      expect(wide.request.params.get('from')).toBe(lastYear().from);
      expect(wide.request.params.get('q')).toBe('DBH');
      await screen.reply(wide, pageOf([]));
      expect(screen.text()).not.toContain('12 tháng');
      await screen.click('Bỏ lọc');
      const back = screen.request('GET', '/api/sales-orders');
      expect(back.request.params.has('q')).toBe(false);
      expect(back.request.params.get('from')).toBe(recentRange().from);
    });
  });

  describe('lập đơn', () => {
    const cell = (row: number, field: string) =>
      screen
        .root()
        .querySelector<HTMLInputElement>(`td[data-row="${String(row)}"][data-field="${field}"] :is(input, select)`)!;

    /** Chọn mặt hàng ở ô tra cứu của một dòng, như người dùng gõ rồi chọn gợi ý đầu. */
    async function pick(input: HTMLInputElement, path: string, rows: object[]): Promise<void> {
      input.focus();
      await screen.type(input, 'gh');
      await new Promise((resolve) => setTimeout(resolve, 320));
      await screen.reply(screen.request('GET', path), pageOf(rows));
      document.querySelector<HTMLElement>('[role="option"]')?.click();
      await screen.settle();
    }
    const item = (id: string) => ({ id, code: id.toUpperCase(), name: `Hàng ${id}`, itemType: 'FINISHED_GOOD' });
    async function units(id: string, conversions: object[] = []): Promise<void> {
      await screen.reply(screen.request('GET', `/api/items/${id}`), { ...item(id), baseUomId: 'cai' });
      const target = screen.pending(`/api/items/${id}/uom-conversions`)[0]!;
      await screen.reply(target, pageOf(conversions));
      await screen.nameLabels();
    }

    beforeEach(() => start(SELLER));

    it('chọn mặt hàng thì điền đơn vị cơ sở và giá gợi ý; đổi đơn vị thì tra lại; giá gõ tay thì giữ', async () => {
      await screen.open('/sales/orders/new');
      await pick(cell(0, 'itemId'), '/api/items', [item('ghe'), { ...item('dv'), itemType: 'SERVICE' }]);
      await units('ghe', [
        { uomId: 'thung', status: 'ACTIVE' },
        { uomId: 'cu', status: 'INACTIVE' },
      ]);
      expect(cell(0, 'uomId').value).toBe('cai');
      expect(Array.from(cell(0, 'uomId').querySelectorAll('option')).map((o) => o.value)).toEqual(['cai', 'thung']);
      const first = screen.request('GET', '/api/price-lists/suggested-price');
      expect(first.request.params.get('uomId')).toBe('cai');
      expect(first.request.params.has('customerId')).toBe(false);
      await screen.reply(first, { unitPrice: '100000', priceListId: 'p', priceListCode: 'BG' });
      expect(cell(0, 'unitPrice').value).toBe('100.000');

      await screen.type(cell(0, 'quantity'), '3');
      expect(screen.text('td[data-field="amount"]')).toBe('300.000');
      expect(screen.text('.mep-form-total')).toContain('300.000');

      await screen.type(cell(0, 'unitPrice'), '90.000');
      cell(0, 'uomId').value = 'thung';
      cell(0, 'uomId').dispatchEvent(new Event('change'));
      await screen.settle();
      expect(screen.pending('/api/price-lists/suggested-price')).toHaveLength(0);
      expect(cell(0, 'unitPrice').value).toBe('90.000');
    });

    it('chọn khách hàng sau thì tra lại giá của dòng đã điền sẵn', async () => {
      await screen.open('/sales/orders/new');
      await pick(cell(0, 'itemId'), '/api/items', [item('ghe')]);
      await units('ghe');
      await screen.reply(screen.request('GET', '/api/price-lists/suggested-price'), { unitPrice: '100000' });
      await pick(screen.field('Khách hàng'), '/api/customers', [
        { id: 'k1', code: 'KH-01', name: 'Cơ khí A', taxCode: null },
      ]);
      const again = screen.request('GET', '/api/price-lists/suggested-price');
      expect(again.request.params.get('customerId')).toBe('k1');
      await screen.reply(again, { unitPrice: '80000' });
      expect(cell(0, 'unitPrice').value).toBe('80.000');
    });

    it('chỉ được lập đơn ở một đơn vị thì điền sẵn đơn vị đó', async () => {
      screen.grants.set([
        { permission: 'sales.order:create', orgUnitId: 'cn-a' },
        { permission: 'sales.order:read', orgUnitId: null },
      ]);
      await screen.open('/sales/orders/new');
      await screen.nameLabels();
      expect(screen.field('Đơn vị').value).toBe('tên-cn-a');
    });

    describe('dán từ Excel', () => {
      const PASTED = 'Mã\tĐVT\tSL\tĐơn giá\nGHE\tThùng\t2\t90.000,5\nLA\tCái\t1\nBAN\t\t3';
      const rows = () => screen.root().querySelectorAll('mep-line-grid tbody td.mep-lines-no').length;

      it('xem trước rồi mới thêm; dòng lỗi nằm lại để sửa; không tra lại từng mặt hàng; giá đã dán thì giữ', async () => {
        await screen.open('/sales/orders/new');
        await pasteRows(screen, PASTED, [itemByCode('GHE'), itemByCode('BAN')]);
        expect(rows()).toBe(1);
        expect(screen.text('[data-testid="paste-summary"]')).toBe('2 dòng dùng được, 1 dòng cần sửa.');
        expect(screen.text('.mep-paste-preview')).toContain('Không có mặt hàng mã LA.');
        await screen.click('Thêm 2 dòng');
        await screen.nameLabels();
        expect(rows()).toBe(2);
        expect(screen.field('Dán vùng đã chép').value).toBe('LA\tCái\t1');
        expect(screen.text('.mep-paste')).toContain('Đã thêm 2 dòng. Sửa các dòng còn lại dưới đây.');
        expect(cell(0, 'uomId').value).toBe('thung');
        expect(cell(0, 'quantity').value).toBe('2');
        expect(cell(0, 'unitPrice').value).toBe('90.000,5');
        expect(cell(1, 'uomId').value).toBe('cai');
        expect(screen.pending('/api/items/ghe')).toHaveLength(0);
        await pick(screen.field('Khách hàng'), '/api/customers', [
          { id: 'k1', code: 'KH-01', name: 'Cơ khí A', taxCode: null },
        ]);
        expect(screen.pending('/api/price-lists/suggested-price')).toHaveLength(0);

        await pasteRows(screen, 'BAN\tCái\t1', [itemByCode('BAN')]);
        await screen.click('Thêm 1 dòng');
        expect(rows()).toBe(3);
        expect(screen.root().querySelector('.mep-paste')).toBeNull();
        expect(screen.text('.mep-paste-done')).toBe('Đã thêm 1 dòng.');
      });

      it('1.250 thì hỏi trước khi cho thêm', async () => {
        await screen.open('/sales/orders/new');
        await pasteRows(screen, 'GHE\tCái\t1.250', [itemByCode('GHE')]);
        expect(screen.buttons()).toContain('Thêm 0 dòng');
        expect(screen.text('fieldset')).toContain('Số “1.250” là số nào?');
        const [comma, dot] = Array.from(screen.root().querySelectorAll<HTMLInputElement>('fieldset input'));
        dot?.click();
        await screen.settle();
        expect(screen.text('.mep-paste-preview tbody')).toContain('1,25');
        comma?.click();
        await screen.settle();
        await screen.click('Thêm 1 dòng');
        expect(cell(0, 'quantity').value).toBe('1.250');
      });

      it('mã tra không được thì thử lại; dịch vụ và quá 200 dòng thì không nhận', async () => {
        await screen.open('/sales/orders/new');
        await screen.click('Dán từ Excel');
        await screen.type(screen.field('Dán vùng đã chép'), 'DV\t\t1');
        await new Promise((resolve) => setTimeout(resolve, 320));
        await screen.problem(screen.request('GET', '/api/items/by-codes'), 503, 'MEP-API-BUSY');
        await screen.click('Thử lại');
        await new Promise((resolve) => setTimeout(resolve, 320));
        await screen.reply(screen.request('GET', '/api/items/by-codes'), [itemByCode('DV', { itemType: 'SERVICE' })]);
        expect(screen.text('.mep-paste-preview')).toContain('Đây là dịch vụ');
        await screen.type(screen.field('Dán vùng đã chép'), 'GHE\t\t1\n'.repeat(201));
        await new Promise((resolve) => setTimeout(resolve, 320));
        expect(screen.pending('/api/items/by-codes')).toHaveLength(0);
        expect(screen.text('.mep-paste')).toContain('Đang dán 201 dòng');
      });

      it('hơn 50 mã thì tra làm nhiều lần', async () => {
        await screen.open('/sales/orders/new');
        const codes = Array.from({ length: 60 }, (_, at) => `H${String(at)}`);
        await pasteRows(
          screen,
          codes.map((code) => `${code}\t\t1`).join('\n'),
          codes.slice(0, 50).map((c) => itemByCode(c)),
        );
        const second = screen.request('GET', '/api/items/by-codes');
        expect(second.request.params.getAll('codes')).toEqual(codes.slice(50));
        await screen.reply(
          second,
          codes.slice(50).map((c) => itemByCode(c)),
        );
        expect(screen.buttons()).toContain('Thêm 60 dòng');
      });
    });

    it('đơn không có dòng nào thì báo, không gửi', async () => {
      await screen.open('/sales/orders/new');
      await screen.click('Lưu nháp');
      expect(screen.text()).toContain('Cần ít nhất một dòng hàng.');
      expect(screen.pending('/api/sales-orders')).toHaveLength(0);
    });
  });

  describe('sửa bản nháp', () => {
    beforeEach(() => start(SELLER));

    async function edit(view = order()): Promise<void> {
      await openOrder(view);
      await screen.click('Sửa');
      for (const target of screen.pending('/api/items/ghe')) {
        await screen.reply(target, { id: 'ghe', baseUomId: 'cai' });
      }
      for (const target of screen.pending('/api/items/ghe/uom-conversions')) {
        await screen.reply(target, pageOf([]));
      }
      await screen.nameLabels();
    }

    it('mở form không tra lại giá đã lưu; lưu gửi If-Match và bỏ dòng trống cuối', async () => {
      await edit();
      expect(screen.pending('/api/price-lists/suggested-price')).toHaveLength(0);
      const price = screen.root().querySelector<HTMLInputElement>('td[data-field="unitPrice"] input');
      expect(price?.value).toBe('100.000');
      await screen.type(screen.field('Diễn giải'), 'Bán ghế đợt 2');
      await screen.click('+ Thêm dòng');
      await screen.click('Lưu nháp');
      const put = screen.request('PUT', ORDER);
      expect(put.request.headers.get('If-Match')).toBe('"3"');
      expect(put.request.body).toEqual({
        customerId: 'k1',
        warehouseId: 'kho1',
        orgUnitId: 'cn-a',
        docDate: '2026-12-20',
        deliveryDate: null,
        description: 'Bán ghế đợt 2',
        lines: [{ itemId: 'ghe', uomId: 'cai', quantity: '10', unitPrice: '100000', discountPercent: '0' }],
      });
      await screen.reply(put, order({ description: 'Bán ghế đợt 2', version: 4 }), 4);
      expect(screen.notifier.infos).toContain('Đã lưu nháp');
      expect(screen.text('.mep-facts')).toContain('Bán ghế đợt 2');
    });

    it('lỗi của lõi vào đúng ô của đúng dòng', async () => {
      await edit(order({ lines: [line(), line({ id: 'l2', lineNo: 2 })] }));
      await screen.click('Lưu nháp');
      await screen.problem(screen.request('PUT', ORDER), 400, 'MEP-API-VALIDATION', [
        { field: 'lines[1].unitPrice', message: 'Không có giá trong bảng giá.' },
      ]);
      expect(screen.text('td[data-row="1"][data-field="unitPrice"]')).toContain('Không có giá trong bảng giá.');
      expect(screen.text('td[data-row="0"][data-field="unitPrice"]')).not.toContain('Không có giá');
    });

    it('đơn từ báo giá: khách hàng khóa; đơn nhập từ sổ cũ: không có nút Sửa, có câu nói vì sao', async () => {
      await edit(order({ quotationId: 'bg1' }));
      expect(screen.field('Khách hàng').disabled).toBe(true);
      screen.dispose();
      start(SELLER);
      await openOrder(order({ openingRef: 'SO-CU-1' }));
      expect(screen.buttons()).not.toContain('Sửa');
      expect(screen.buttons()).toContain('Xóa');
      expect(screen.text()).toContain('không sửa được');
    });

    it('đang sửa thì không có nút Gửi duyệt; người khác sửa giữa chừng thì form giữ nguyên', async () => {
      await edit();
      expect(screen.buttons()).not.toContain('Gửi duyệt');
      await screen.type(screen.field('Diễn giải'), 'Đang gõ');
      screen.change('sal.sales_order', ['d1']);
      await screen.settle();
      expect(screen.pending(ORDER)).toHaveLength(0);
      expect(screen.field('Diễn giải').value).toBe('Đang gõ');
    });

    it('xóa nháp thì hỏi, gửi If-Match rồi về danh sách', async () => {
      await openOrder(order());
      await screen.click('Xóa');
      expect(screen.notifier.questions[0]?.danger).toBe(true);
      const remove = screen.request('DELETE', ORDER);
      expect(remove.request.headers.get('If-Match')).toBe('"3"');
      await screen.reply(remove, null, 3, 204);
      expect(TestBed.inject(Router).url).toBe('/sales/orders');
    });
  });

  describe('gửi duyệt', () => {
    it('hàng thiếu hiện ra và ở lại sau lần tải ngầm; đơn vượt hạn mức nói rõ mức dùng', async () => {
      start(SELLER);
      await openOrder(order());
      screen.notifier.answer = { comment: 'Gấp' };
      await screen.click('Gửi duyệt');
      const submit = screen.request('POST', `${ORDER}/submit`);
      expect(submit.request.body).toEqual({ comment: 'Gấp' });
      expect(submit.request.context.has(IDEMPOTENCY_KEY)).toBe(true);
      const pending = order({
        status: 'PENDING_APPROVAL',
        exceptionReason: 'CREDIT_LIMIT',
        creditLimit: '1000000',
        creditExposure: '5100000',
      });
      await screen.reply(submit, { order: pending, shortages: [{ itemId: 'ghe', required: '10', available: '4' }] }, 4);
      await desk(pending, approval({ canApprove: false, canReturn: false, blockedReason: 'PERMISSION' }));
      expect(screen.text('[data-testid="order-shortages"]')).toContain('tên-ghe: cần 10, còn bán được 4');
      expect(screen.text('[data-testid="order-exception"]')).toContain('5.100.000');
      expect(screen.text()).toContain('Đang chờ duyệt: Trưởng phòng kinh doanh');
      expect(screen.buttons()).not.toContain('Duyệt');

      screen.change('sal.sales_order', ['d1']);
      await screen.reply(screen.request('GET', ORDER), pending, 4);
      expect(screen.text('[data-testid="order-shortages"]')).toContain('cần 10');
    });
  });

  describe('giao hàng', () => {
    const DELIVERER = [
      ...SELLER,
      'inventory.stock-move:create',
      'inventory.stock-move:read',
      'sales.quote:read',
      'sales.invoice:read',
      'sales.return:read',
    ];
    const approved = (extra: Partial<SalesOrderView> = {}) =>
      order({ status: 'APPROVED', docNo: 'DBH-2026-000001', quotationId: 'bg1', ...extra });

    it('đơn đã duyệt: lập được phiếu xuất; các lần giao, chuỗi chứng từ và phần còn chờ hóa đơn hiện ra', async () => {
      start(DELIVERER);
      await openOrder(approved({ deliveryProgress: 'PARTIAL', lines: [line({ deliveredQuantity: '4' })] }));
      const moves = screen.request('GET', '/api/stock-moves');
      expect(moves.request.params.get('sourceDocId')).toBe('d1');
      await screen.reply(moves, pageOf([{ id: 'px1', status: 'POSTED', direction: 'ISSUE' }]));
      await screen.reply(screen.request('GET', '/api/sales-invoices'), pageOf([{ id: 'hd1', status: 'APPROVED' }]));
      await screen.reply(screen.request('GET', '/api/sales-returns'), pageOf([]));
      const deliveries = screen.request('GET', '/api/delivery-lines');
      expect(deliveries.request.params.get('salesOrderId')).toBe('d1');
      await screen.reply(
        deliveries,
        pageOf([
          {
            id: 'g1',
            deliveredOn: '2026-12-22',
            itemId: 'ghe',
            baseQuantity: '4',
            invoicedQuantity: '1',
            remainingQuantity: '3',
            stockMoveId: 'px1',
          },
        ]),
      );
      await screen.nameLabels();
      const deliver = Array.from(screen.root().querySelectorAll('a')).find(
        (a) => a.textContent.trim() === 'Lập phiếu xuất',
      );
      expect(deliver?.getAttribute('href')).toBe(
        '/inventory/moves/new?sourceDocType=SALES_ORDER&sourceDocId=d1&moveType=SALES',
      );
      expect(screen.text('mep-data-table')).toContain('Chờ hóa đơn cho 3');
      const related = Array.from(screen.root().querySelectorAll('[data-testid="related"] li'));
      expect(related.map((item) => item.querySelector('a')?.getAttribute('href') ?? null)).toEqual([
        '/sales/quotations/bg1',
        '/inventory/moves/px1',
        '/sales/invoices/hd1',
      ]);
      // Người bán hàng không lập hóa đơn.
      expect(linkTo(screen, 'Lập hóa đơn')).toBeNull();
    });

    it('kế toán lập hóa đơn từ trang đơn khi còn hàng đã giao chưa lên hóa đơn, kể cả đơn đã đóng', async () => {
      const waiting = (remainingQuantity: string) => pageOf([{ id: 'g1', itemId: 'ghe', remainingQuantity }]);
      const open = async (remaining: string) => {
        start(['sales.order:read', 'sales.invoice:read', 'sales.invoice:create']);
        await openOrder(approved({ deliveryProgress: 'PARTIAL', closedAt: '2026-12-28T02:00:00Z', closedBy: ME }));
        await screen.reply(screen.request('GET', '/api/sales-invoices'), pageOf([]));
        await screen.reply(screen.request('GET', '/api/delivery-lines'), waiting(remaining));
      };
      await open('3');
      expect(linkTo(screen, 'Lập hóa đơn')).toBe('/sales/invoices/new?customerId=k1&orgUnitId=cn-a&salesOrderId=d1');
      screen.dispose();
      await open('0');
      expect(linkTo(screen, 'Lập hóa đơn')).toBeNull();
    });

    it('giao đủ hoặc đã đóng thì không còn nút lập phiếu xuất; chưa giao lần nào thì không hỏi các lần giao', async () => {
      start(DELIVERER);
      await openOrder(approved({ deliveryProgress: 'FULL' }));
      expect(screen.text('mep-page-header')).not.toContain('Lập phiếu xuất');
      screen.dispose();
      start(DELIVERER);
      await openOrder(approved({ closedAt: '2026-12-28T02:00:00Z', closedBy: ME, closeReason: 'Khách hủy' }));
      expect(screen.text('mep-page-header')).not.toContain('Lập phiếu xuất');
      expect(screen.pending('/api/delivery-lines')).toHaveLength(0);
    });
  });

  describe('duyệt', () => {
    const pending = order({ status: 'PENDING_APPROVAL' });
    beforeEach(() => start(MANAGER));

    it('duyệt gửi If-Match của bản đang đọc; xong thì có số, hết nút duyệt và hiện số đang giữ', async () => {
      await openOrder(pending);
      screen.notifier.answer = { comment: 'Đồng ý' };
      await screen.click('Duyệt');
      const approve = screen.request('POST', `${ORDER}/approve`);
      expect(approve.request.headers.get('If-Match')).toBe('"3"');
      expect(approve.request.body).toEqual({ comment: 'Đồng ý', exceptionReason: null });
      const done = order({ status: 'APPROVED', docNo: 'DBH-2026-000001', lines: [line({ reservedQuantity: '4' })] });
      await screen.reply(approve, done, 4);
      await desk(done);
      expect(screen.text('h1')).toBe('Đơn bán DBH-2026-000001');
      expect(screen.notifier.infos).toContain('Đã duyệt đơn bán');
      expect(screen.buttons()).not.toContain('Duyệt');
      expect(screen.text('td[data-field="reservedQuantity"]')).toBe('4');
      expect(mfa.require).not.toHaveBeenCalled();
    });

    it('đơn đổi trong lúc hộp thoại còn mở thì không gửi, mời xem lại', async () => {
      await openOrder(pending);
      screen.notifier.whileAsking = () => {
        screen.change('sal.sales_order', ['d1']);
        for (const target of screen.pending(ORDER)) {
          target.flush({ ...pending, totalAmount: '9900000' }, { headers: { ETag: '"4"' } });
        }
      };
      await screen.click('Duyệt');
      expect(screen.pending(`${ORDER}/approve`)).toHaveLength(0);
      expect(screen.notifier.infos).toContain('Chứng từ vừa được cập nhật');
    });

    it('không duyệt được thì không có nút Duyệt, có câu nói vì sao; ngoại lệ được bật thì có nút riêng kèm lý do', async () => {
      await openOrder(
        pending,
        approval({ canApprove: false, blockedReason: 'EDITED', exceptionAllowed: true, mfaRequired: true }),
      );
      expect(screen.buttons()).not.toContain('Duyệt');
      expect(screen.text('[data-testid="approve-blocked"]')).toContain('Bạn đã sửa chứng từ này');
      mfa.require.mockResolvedValueOnce(false);
      await screen.click('Duyệt bằng ngoại lệ');
      expect(screen.notifier.questions).toHaveLength(0);
      screen.notifier.answer = { comment: 'Khách cần gấp trong ngày' };
      await screen.click('Duyệt bằng ngoại lệ');
      expect(screen.notifier.questions[0]?.comment).toMatchObject({ required: true, minLength: 10 });
      expect(screen.request('POST', `${ORDER}/approve`).request.body).toEqual({
        comment: null,
        exceptionReason: 'Khách cần gấp trong ngày',
      });
    });

    it('trả về bắt buộc ý kiến; bấm quay lại thì không gửi gì', async () => {
      await openOrder(pending);
      screen.notifier.answer = null;
      await screen.click('Trả về Nháp');
      expect(screen.notifier.questions[0]?.comment?.required).toBe(true);
      expect(screen.pending(`${ORDER}/return`)).toHaveLength(0);
      screen.notifier.answer = { comment: 'Sai giá' };
      await screen.click('Trả về Nháp');
      expect(screen.request('POST', `${ORDER}/return`).request.body).toEqual({ comment: 'Sai giá' });
    });

    it('không tải được trạng thái duyệt thì nói rõ và thử lại được', async () => {
      await screen.open('/sales/orders/d1');
      await screen.reply(screen.request('GET', ORDER), pending, 3);
      await screen.problem(screen.request('GET', APPROVAL), 500, 'MEP-API-INTERNAL');
      expect(screen.buttons()).not.toContain('Duyệt');
      expect(screen.text()).toContain('Chưa tải được trạng thái duyệt');
      await screen.click('Thử lại');
      await desk(pending);
      expect(screen.buttons()).toContain('Duyệt');
    });

    it('đóng đơn đã duyệt kèm lý do; đơn đã đóng thì hiện ai đóng và vì sao', async () => {
      const approved = order({ status: 'APPROVED', docNo: 'DBH-2026-000001' });
      await openOrder(approved);
      screen.notifier.answer = { comment: 'Khách hủy phần còn lại' };
      await screen.click('Đóng đơn');
      const close = screen.request('POST', `${ORDER}/close`);
      expect(close.request.body).toEqual({ reason: 'Khách hủy phần còn lại' });
      const closed = {
        ...approved,
        closedAt: '2026-12-28T02:00:00Z',
        closedBy: ME,
        closeReason: 'Khách hủy phần còn lại',
      };
      await screen.reply(close, closed, 4);
      await desk(closed);
      expect(screen.buttons()).not.toContain('Đóng đơn');
      expect(screen.text('.mep-note')).toContain(`tên-${ME}`);
    });

    it('đơn ngoài phạm vi hoặc không có: nói không mở được, không có nút nào', async () => {
      await screen.open('/sales/orders/d1');
      await screen.problem(screen.request('GET', ORDER), 404, 'MEP-API-NOT-FOUND');
      expect(screen.text('[role="alert"]')).toContain('Không mở được đơn bán.');
      expect(screen.buttons()).toEqual(['Thử lại']);
    });
  });
});
