import type { QuotationView } from '@api/generated';
import { approval, itemUnits, linkTo } from '@core/testing/documents';
import { pageOf } from '@core/testing/forms';
import type { Screen } from '@core/testing/screen';
import { vietnamToday } from '@shared/dates';
import { salesScreen } from '../common/sales-screen';
import { validityOn } from './validity';

const ID = '01900000-0000-7000-8000-000000000001';
const URL = `/api/quotations/${ID}`;
const SELLER = [
  'sales.quote:read',
  'sales.quote:create',
  'sales.order:read',
  'sales.order:create',
  'sales.price-list:read',
];

const quotation = (extra: Partial<QuotationView> = {}): QuotationView => ({
  id: ID,
  docNo: null,
  docDate: '2026-12-20',
  orgUnitId: 'cn-a',
  status: 'DRAFT',
  customerId: 'k1',
  validUntil: null,
  description: 'Bàn ghế văn phòng',
  amount: '1000000',
  vatAmount: '100000',
  totalAmount: '1100000',
  salesOrderId: null,
  lines: [
    {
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
    },
  ],
  version: 3,
  ...extra,
});
const approved = (extra: Partial<QuotationView> = {}): QuotationView =>
  quotation({ status: 'APPROVED', docNo: 'BG-2026-000001', ...extra });

describe('thời hạn của báo giá', () => {
  it.each([
    ['2026-12-19', '2026-12-31', 'EARLY'],
    ['2026-12-20', '2026-12-31', 'VALID'],
    ['2026-12-31', '2026-12-31', 'VALID'],
    ['2027-01-01', '2026-12-31', 'EXPIRED'],
    ['2036-01-01', null, 'VALID'],
  ])('ngày %s, hiệu lực đến %s: %s', (day, validUntil, state) => {
    expect(validityOn({ docDate: '2026-12-20', validUntil }, day)).toBe(state);
  });
});

describe('màn hình báo giá', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  async function openPage(view: QuotationView, permissions = SELLER): Promise<void> {
    screen = salesScreen(permissions);
    await screen.open(`/sales/quotations/${ID}`);
    await screen.reply(screen.request('GET', URL), view, 3);
    await screen.reply(
      screen.request('GET', `/api/documents/QUOTATION/${ID}/approval`),
      approval({ status: view.status }),
    );
    await screen.reply(screen.request('GET', `${URL}/history`), []);
    await screen.nameLabels();
  }

  it('lọc "Chờ lập đơn bán" gửi awaitingOrder', async () => {
    screen = salesScreen(SELLER);
    await screen.open('/sales/quotations?awaitingOrder=true');
    const list = screen.request('GET', '/api/quotations');
    expect(list.request.params.get('awaitingOrder')).toBe('true');
    await screen.reply(list, pageOf([approved()]));
    expect(linkTo(screen, 'BG-2026-000001')).toBe(`/sales/quotations/${ID}`);
  });

  it('sửa bản nháp: giữ đơn vị tính và giá đã lưu, gửi If-Match', async () => {
    await openPage(quotation());
    await screen.click('Sửa');
    await itemUnits(screen, 'ghe', 'cai');
    expect(screen.pending('/api/price-lists/suggested-price')).toHaveLength(0);
    await screen.type(screen.field('Có hiệu lực đến'), '31/12/2026');
    await screen.click('Lưu nháp');
    const put = screen.request('PUT', URL);
    expect(put.request.headers.get('If-Match')).toBe('"3"');
    expect(put.request.body).toEqual({
      customerId: 'k1',
      orgUnitId: 'cn-a',
      docDate: '2026-12-20',
      validUntil: '2026-12-31',
      description: 'Bàn ghế văn phòng',
      lines: [{ itemId: 'ghe', uomId: 'cai', quantity: '10', unitPrice: '100000', discountPercent: '0' }],
    });
  });

  it('đã duyệt thì có "Lập đơn bán"; đã thành đơn thì mất nút, có liên kết tới đơn', async () => {
    await openPage(approved());
    expect(linkTo(screen, 'Lập đơn bán')).toBe(`/sales/orders/new?quotationId=${ID}`);
    screen.dispose();
    await openPage(approved({ salesOrderId: 'don1' }));
    expect(linkTo(screen, 'Lập đơn bán')).toBeNull();
    expect(screen.root().querySelector('[data-testid="related"] a')?.getAttribute('href')).toBe('/sales/orders/don1');
  });

  it('hết hiệu lực thì nói rõ; người chỉ duyệt không có nút lập đơn', async () => {
    await openPage(approved({ docDate: '2026-01-05', validUntil: '2026-01-31' }), ['sales.quote:read']);
    expect(screen.text('[data-testid="quotation-expired"]')).toContain('31/01/2026');
    expect(linkTo(screen, 'Lập đơn bán')).toBeNull();
  });

  describe('lập đơn bán từ báo giá', () => {
    async function openNew(view: QuotationView): Promise<void> {
      screen = salesScreen(SELLER);
      await screen.open(`/sales/orders/new?quotationId=${ID}`);
      await screen.reply(screen.request('GET', URL), view, 3);
      await screen.nameLabels();
    }

    it('chỉ hỏi kho và ngày, gửi from-quotation rồi mở đơn nháp', async () => {
      const today = vietnamToday();
      await openNew(approved({ docDate: today }));
      expect(screen.text('h1')).toBe('Lập đơn bán theo BG-2026-000001');
      expect(screen.text('.mep-facts')).toContain('tên-k1');
      await screen.click('Lập đơn nháp');
      expect(screen.pending('/api/sales-orders/from-quotation')).toHaveLength(0);
      const warehouse = screen.field('Kho xuất');
      warehouse.focus();
      await screen.type(warehouse, 'kho');
      await new Promise((resolve) => setTimeout(resolve, 320));
      await screen.reply(screen.request('GET', '/api/warehouses'), pageOf([{ id: 'kho1', code: 'K1', name: 'Kho' }]));
      document.querySelector<HTMLElement>('[role="option"]')?.click();
      await screen.settle();
      await screen.click('Lập đơn nháp');
      const post = screen.request('POST', '/api/sales-orders/from-quotation');
      expect(post.request.body).toEqual({
        quotationId: ID,
        warehouseId: 'kho1',
        docDate: today,
        deliveryDate: null,
        description: 'Bàn ghế văn phòng',
      });
      await screen.reply(post, { id: 'don1', status: 'DRAFT', docNo: null, lines: [] }, 1, 201);
      expect(screen.pending('/api/sales-orders/don1')).toHaveLength(1);
    });

    it('báo giá đã hết hiệu lực thì để trống ngày đơn và nhắc thời hạn', async () => {
      await openNew(approved({ docDate: '2026-01-05', validUntil: '2026-01-31' }));
      expect(screen.field('Ngày đơn').value).toBe('');
      expect(screen.text('form')).toContain('Từ 05/01/2026 đến 31/01/2026');
    });
  });

  it('tải bản in của báo giá', async () => {
    await openPage(approved());
    await screen.click('Tải bản in');
    expect(screen.request('GET', `${URL}/pdf`).request.responseType).toBe('arraybuffer');
  });
});
