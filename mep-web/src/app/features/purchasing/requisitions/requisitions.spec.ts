import type { RequisitionView } from '@api/generated';
import { approval, itemUnits, linkTo } from '@core/testing/documents';
import { pageOf } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { purchasingScreen } from '../common/purchasing-screen';

const ID = '01900000-0000-7000-8000-000000000001';
const URL = `/api/requisitions/${ID}`;
const BUYER = [
  'purchasing.requisition:read',
  'purchasing.requisition:create',
  'purchasing.rfq:read',
  'purchasing.rfq:create',
  'purchasing.order:read',
  'purchasing.order:create',
];

const requisition = (extra: Partial<RequisitionView> = {}): RequisitionView => ({
  id: ID,
  docNo: null,
  docDate: '2026-12-20',
  orgUnitId: 'xuong',
  status: 'DRAFT',
  description: 'Thép cho tháng 1',
  purchaseOrderId: null,
  lines: [{ id: 'l1', lineNo: 1, itemId: 'thep', uomId: 'kg', quantity: '500', needDate: '2027-01-05', note: null }],
  version: 1,
  ...extra,
});

describe('màn hình đề nghị mua', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  async function openPage(view: RequisitionView, permissions = BUYER, rfqs: object[] = []): Promise<void> {
    screen = purchasingScreen(permissions);
    await screen.open(`/purchasing/requisitions/${ID}`);
    await screen.reply(screen.request('GET', URL), view, 3);
    await screen.reply(
      screen.request('GET', `/api/documents/REQUISITION/${ID}/approval`),
      approval({ status: view.status }),
    );
    await screen.reply(screen.request('GET', `${URL}/history`), []);
    for (const target of screen.pending('/api/rfqs')) {
      expect(target.request.params.get('requisitionId')).toBe(ID);
      await screen.reply(target, pageOf(rfqs));
    }
    await screen.nameLabels();
  }

  it('lọc "Chờ lập đơn mua" gửi awaitingOrder', async () => {
    screen = purchasingScreen(BUYER);
    await screen.open('/purchasing/requisitions?awaitingOrder=true');
    const list = screen.request('GET', '/api/requisitions');
    expect(list.request.params.get('awaitingOrder')).toBe('true');
    await screen.reply(list, pageOf([{ ...requisition({ status: 'APPROVED', docNo: 'DNM-2026-000001' }) }]));
    expect(linkTo(screen, 'DNM-2026-000001')).toBe(`/purchasing/requisitions/${ID}`);
  });

  it('sửa bản nháp: giữ đơn vị tính đã lưu, gửi If-Match, bỏ dòng trống', async () => {
    await openPage(requisition());
    await screen.click('Sửa');
    await itemUnits(screen, 'thep', 'tan');
    await screen.type(screen.field('Mua để làm gì'), 'Thép cho quý 1');
    await screen.click('+ Thêm dòng');
    await screen.click('Lưu nháp');
    const put = screen.request('PUT', URL);
    expect(put.request.headers.get('If-Match')).toBe('"3"');
    expect(put.request.body).toEqual({
      orgUnitId: 'xuong',
      docDate: '2026-12-20',
      description: 'Thép cho quý 1',
      lines: [{ itemId: 'thep', uomId: 'kg', quantity: '500', needDate: '2027-01-05', note: null }],
    });
  });

  it('đã duyệt, chưa thành đơn: có "Lập đơn mua" và "Hỏi giá", kèm các lần hỏi giá đã có', async () => {
    await openPage(requisition({ status: 'APPROVED', docNo: 'DNM-2026-000001' }), BUYER, [
      { id: 'r1', code: 'HG-01', status: 'OPEN' },
    ]);
    expect(linkTo(screen, 'Lập đơn mua')).toBe(`/purchasing/orders/new?requisitionId=${ID}`);
    expect(linkTo(screen, 'Hỏi giá')).toBe(`/purchasing/rfqs/new?requisitionId=${ID}`);
    expect(linkTo(screen, 'HG-01')).toBe('/purchasing/rfqs/r1');
    expect(screen.text('[data-testid="requisition-rfqs"]')).toContain('Đang hỏi giá');
  });

  it('đã thành đơn thì hai nút đó mất, có liên kết tới đơn', async () => {
    await openPage(requisition({ status: 'APPROVED', docNo: 'DNM-2026-000001', purchaseOrderId: 'don1' }));
    expect(linkTo(screen, 'Lập đơn mua')).toBeNull();
    expect(linkTo(screen, 'Hỏi giá')).toBeNull();
    const link = screen.root().querySelector('[data-testid="requisition-order"] a');
    expect(link?.getAttribute('href')).toBe('/purchasing/orders/don1');
  });

  it('người chỉ được đề nghị thì không thấy việc của phòng mua và không gọi danh sách hỏi giá', async () => {
    await openPage(requisition({ status: 'APPROVED', docNo: 'DNM-2026-000001' }), BUYER.slice(0, 2));
    expect(linkTo(screen, 'Lập đơn mua')).toBeNull();
    expect(linkTo(screen, 'Hỏi giá')).toBeNull();
    expect(screen.pending('/api/rfqs')).toHaveLength(0);
  });
});
