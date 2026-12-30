import type { RfqView } from '@api/generated';
import { linkTo } from '@core/testing/documents';
import { pageOf, pick } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { purchasingScreen } from '../common/purchasing-screen';
import { comparePrices, lowestTotals } from './rfq-comparison';

const ID = '01900000-0000-7000-8000-000000000003';
const REQUISITION = '01900000-0000-7000-8000-000000000001';
const URL = `/api/rfqs/${ID}`;
const BUYER = [
  'purchasing.rfq:read',
  'purchasing.rfq:create',
  'purchasing.rfq:update',
  'purchasing.order:create',
  'purchasing.order:read',
  'purchasing.price:read',
  'purchasing.requisition:read',
];

const quote = (rfqLineId: string, unitPrice: string | null) => ({ rfqLineId, unitPrice });
const rfq = (extra: Partial<RfqView> = {}): RfqView => ({
  id: ID,
  code: 'HG-01',
  description: 'Hỏi giá thép',
  orgUnitId: 'cn-a',
  responseDue: '2026-12-30',
  requisitionId: null,
  status: 'OPEN',
  selectedSupplierId: null,
  cancelReason: null,
  purchaseOrderId: null,
  lines: [
    { id: 'd1', lineNo: 1, itemId: 'thep', uomId: 'kg', quantity: '100' },
    { id: 'd2', lineNo: 2, itemId: 'oc', uomId: 'cai', quantity: '10' },
  ],
  suppliers: [
    {
      supplierId: 'a',
      note: null,
      complete: true,
      amount: '2050000',
      quotes: [quote('d1', '20000'), quote('d2', '5000')],
    },
    {
      supplierId: 'b',
      note: 'Giao 7 ngày',
      complete: true,
      amount: '1960000',
      quotes: [quote('d1', '19000'), quote('d2', '6000')],
    },
    { supplierId: 'c', note: null, complete: false, amount: null, quotes: [quote('d1', '18000')] },
    { supplierId: 'd', note: null, complete: false, amount: null, quotes: [] },
  ],
  version: 1,
  ...extra,
});

describe('so sánh báo giá', () => {
  it('đánh dấu giá thấp nhất từng dòng, kể cả của nơi báo thiếu; tổng chỉ xét nơi báo đủ', () => {
    const lines = comparePrices(rfq());
    const lowest = lines.map(({ prices }) => prices.filter((p) => p.lowest).map((p) => p.supplierId));
    expect(lowest).toEqual([['c'], ['a']]);
    expect([...lowestTotals(rfq().suppliers)]).toEqual(['b']);
  });

  it('một nơi báo thì không gọi là thấp nhất; bằng nhau thì cùng thấp nhất; so theo số, không theo chữ', () => {
    const [first, second] = rfq().suppliers;
    const only = comparePrices(rfq({ suppliers: [first!] }));
    expect(only.flatMap(({ prices }) => prices).some(({ lowest }) => lowest)).toBe(false);
    const same = comparePrices(
      rfq({
        suppliers: [
          { ...first!, quotes: [quote('d1', '9000'), quote('d2', '5000.0000')] },
          { ...second!, quotes: [quote('d1', '10000'), quote('d2', '5000')] },
        ],
      }),
    );
    expect(same[0]?.prices.map(({ lowest }) => lowest)).toEqual([true, false]);
    expect(same[1]?.prices.map(({ lowest }) => lowest)).toEqual([true, true]);
  });
});

describe('màn hình yêu cầu báo giá', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });
  async function openPage(view: RfqView, permissions = BUYER): Promise<void> {
    screen = purchasingScreen(permissions);
    await screen.open(`/purchasing/rfqs/${ID}`);
    await screen.reply(screen.request('GET', URL), view, 3);
    await screen.nameLabels();
  }
  const priceInput = (row: number) =>
    screen.root().querySelector<HTMLInputElement>(`td[data-row="${String(row)}"][data-field="unitPrice"] input`)!;

  it('danh sách: lọc trạng thái, bỏ giá trị lạ', async () => {
    screen = purchasingScreen(BUYER);
    await screen.open('/purchasing/rfqs?status=LA&q=thep');
    const list = screen.request('GET', '/api/rfqs');
    expect(list.request.params.has('status')).toBe(false);
    expect(list.request.params.get('q')).toBe('thep');
    expect(list.request.params.get('sort')).toBe('createdAt,desc');
    await screen.reply(list, pageOf([rfq()]));
    expect(linkTo(screen, 'HG-01')).toBe(`/purchasing/rfqs/${ID}`);
  });

  it('lập từ đề nghị mua: gợi ý mã, chép hàng, không gửi lines; ô nơi hỏi giá trống thì bỏ; mã trùng báo ở ô mã', async () => {
    screen = purchasingScreen(BUYER);
    await screen.open(`/purchasing/rfqs/new?requisitionId=${REQUISITION}`);
    await screen.reply(screen.request('GET', `/api/requisitions/${REQUISITION}`), {
      id: REQUISITION,
      docNo: 'DNM-2026-000001',
      orgUnitId: 'cn-a',
      status: 'APPROVED',
      description: 'Thép cho tháng 1',
      lines: [{ id: 'x', lineNo: 1, itemId: 'thep', uomId: 'kg', quantity: '100', needDate: null, note: null }],
    });
    await screen.nameLabels();
    expect(screen.field('Mã').value).toBe('HG-DNM-2026-000001');
    await screen.click('Lưu');
    expect(screen.pending('/api/rfqs')).toHaveLength(0);
    await pick(screen, 'Nhà cung cấp 1', '/api/suppliers', [{ id: 'a', code: 'A', name: 'Thép A', taxCode: '01' }]);
    await screen.click('+ Thêm nhà cung cấp');
    await screen.click('Lưu');
    const post = screen.request('POST', '/api/rfqs');
    expect(post.request.body).toEqual({
      code: 'HG-DNM-2026-000001',
      orgUnitId: 'cn-a',
      description: 'Thép cho tháng 1',
      responseDue: null,
      requisitionId: REQUISITION,
      lines: null,
      supplierIds: ['a'],
    });
    await screen.problem(post, 409, 'MEP-PUR-RFQ-CODE-TAKEN');
    expect(screen.field('Mã').getAttribute('aria-invalid')).toBe('true');
  });

  it('bảng so sánh: nhãn thấp nhất, tổng, nơi báo thiếu, ghi chú', async () => {
    await openPage(rfq());
    const rows = Array.from(screen.root().querySelectorAll('mep-rfq-price-table tr')).map((tr) =>
      Array.from(tr.children).map((cell) => cell.textContent.replace(/\s+/g, ' ').trim()),
    );
    expect(rows[1]?.slice(3)).toEqual(['20.000', '19.000', expect.stringMatching(/^18\.000 ?Thấp nhất$/), '—']);
    expect(rows[3]?.slice(1)).toEqual([
      '2.050.000',
      expect.stringMatching(/^1\.960\.000 ?Thấp nhất$/),
      'Báo thiếu dòng',
      'Chưa báo',
    ]);
    expect(rows[4]).toContain('Giao 7 ngày');
  });

  it('ghi giá: dòng để trống không gửi; không thêm, không xóa được dòng', async () => {
    await openPage(rfq());
    const buttons = Array.from(screen.root().querySelectorAll<HTMLElement>('thead button'));
    expect(buttons.map((b) => b.textContent.trim())).toEqual(['Sửa giá', 'Sửa giá', 'Sửa giá', 'Ghi giá']);
    buttons[2]!.click();
    await screen.settle();
    expect(priceInput(0).value).toBe('18.000');
    expect(screen.buttons()).not.toContain('+ Thêm dòng');
    expect(screen.root().querySelector('.mep-lines-remove')).toBeNull();
    await screen.type(priceInput(0), '17.500');
    await screen.click('Lưu báo giá');
    const put = screen.request('PUT', `${URL}/quotes/c`);
    expect(put.request.headers.get('If-Match')).toBe('"3"');
    expect(put.request.body).toEqual({ note: null, lines: [{ rfqLineId: 'd1', unitPrice: '17500' }] });
    await screen.reply(put, rfq(), 4);
    expect(screen.notifier.infos).toContain('Đã ghi báo giá');
    expect(screen.root().querySelector('mep-rfq-price-table')).not.toBeNull();
  });

  it('sửa: nơi đã báo giá thì khóa, nơi chưa báo thì bỏ được', async () => {
    await openPage(rfq());
    await screen.click('Sửa');
    await screen.nameLabels();
    expect(screen.field('Nhà cung cấp 1').disabled).toBe(true);
    screen.root().querySelector<HTMLElement>('[aria-label="Bỏ nhà cung cấp 4"]')!.click();
    await screen.settle();
    await screen.click('Lưu');
    expect(screen.request('PUT', URL).request.body).toEqual({
      description: 'Hỏi giá thép',
      responseDue: '2026-12-30',
      supplierIds: ['a', 'b', 'c'],
    });
  });

  it('chọn nhà cung cấp: chỉ nơi báo đủ, phải tự chọn; xong thì sang đơn mua', async () => {
    await openPage(rfq());
    await screen.click('Chọn nhà cung cấp');
    const radios = Array.from(screen.root().querySelectorAll<HTMLInputElement>('input[type="radio"]'));
    expect(radios).toHaveLength(2);
    await pick(screen, 'Kho nhận', '/api/warehouses', [{ id: 'kho1', code: 'K1', name: 'Kho tổng' }]);
    await screen.click('Chọn và lập đơn mua');
    expect(screen.pending(`${URL}/close`)).toHaveLength(0);
    radios[1]!.click();
    await screen.settle();
    await screen.click('Chọn và lập đơn mua');
    const post = screen.request('POST', `${URL}/close`);
    expect(post.request.headers.get('If-Match')).toBe('"3"');
    expect(post.request.body).toMatchObject({ supplierId: 'b', warehouseId: 'kho1' });
    await screen.reply(post, rfq({ status: 'CLOSED', selectedSupplierId: 'b', purchaseOrderId: 'don1' }), 4);
    expect(screen.pending('/api/purchase-orders/don1')).toHaveLength(1);
  });

  it('đơn đã lập bị xóa thì chọn lại được; đã có đơn thì không', async () => {
    await openPage(rfq({ status: 'CLOSED', selectedSupplierId: 'b' }));
    expect(screen.root().querySelector('[data-testid="rfq-order-removed"]')).not.toBeNull();
    expect(screen.buttons()).toContain('Chọn nhà cung cấp');
    expect(screen.buttons()).not.toContain('Hủy yêu cầu');
    screen.dispose();
    await openPage(rfq({ status: 'CLOSED', selectedSupplierId: 'b', purchaseOrderId: 'don1' }));
    expect(screen.buttons()).not.toContain('Chọn nhà cung cấp');
    expect(screen.root().querySelector('[data-testid="related"] a')?.getAttribute('href')).toBe(
      '/purchasing/orders/don1',
    );
  });

  it('không thấy giá thì không ghi giá được', async () => {
    const hidden = rfq().suppliers.map((s) => ({
      ...s,
      amount: null,
      quotes: s.quotes.map((q) => ({ ...q, unitPrice: null })),
    }));
    await openPage(
      rfq({ suppliers: hidden }),
      BUYER.filter((code) => code !== 'purchasing.price:read'),
    );
    expect(screen.root().querySelectorAll('thead button')).toHaveLength(0);
    expect(screen.text()).toContain('không có quyền xem giá mua');
    expect(screen.text()).toContain('Đã báo đủ');
  });

  it('hủy yêu cầu gửi lý do', async () => {
    await openPage(rfq());
    screen.notifier.answer = { comment: 'Không mua nữa vì hết dự án' };
    await screen.click('Hủy yêu cầu');
    expect(screen.request('POST', `${URL}/cancel`).request.body).toEqual({ reason: 'Không mua nữa vì hết dự án' });
  });
});
