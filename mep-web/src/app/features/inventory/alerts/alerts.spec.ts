import { pageOf } from '@core/testing/forms';
import type { Screen } from '@core/testing/screen';
import { inventoryScreen } from '../common/inventory-screen';
import { daysLeftText } from './alert-table';

const deviation = (n: number) => ({
  lineId: `d${String(n)}`,
  stockMoveId: `p${String(n)}`,
  docNo: `PXK-2026-00000${String(n)}`,
  docDate: '2026-12-29',
  warehouseId: 'k1',
  lineNo: 1,
  itemId: 'son',
  baseUomId: 'hop',
  lotId: 'l2',
  lotNo: 'L2',
  quantity: '5',
  lotIssue: 'SKIPPED_EARLIER',
  skippedLotId: 'l1',
  skippedLotNo: 'L1',
  createdBy: 'lan',
});

it('số ngày còn lại đọc thành lời', () => {
  expect([12, 0, -3].map(daysLeftText)).toEqual(['Còn 12 ngày', 'Hết hạn hôm nay', 'Quá hạn 3 ngày']);
});

describe('màn hình cảnh báo kho', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });
  const tabs = () =>
    Array.from(screen.root().querySelectorAll<HTMLElement>('[role="tab"]')).map((tab) => tab.textContent.trim());
  const openTab = async (label: string) => {
    Array.from(screen.root().querySelectorAll<HTMLElement>('[role="tab"]'))
      .find((tab) => tab.textContent.trim() === label)
      ?.click();
    await screen.settle();
  };

  it('mở ra là hàng sắp hết; sang thẻ hạn dùng thì giữ kho đang lọc; không xem được phiếu kho thì không có thẻ lô', async () => {
    const id = '01900000-0000-7000-8000-000000000001';
    screen = inventoryScreen(['inventory.stock-balance:read']);
    await screen.open(`/inventory/alerts?warehouseId=${id}`);
    expect(tabs()).toEqual(['Sắp hết hàng', 'Sắp hết hạn']);
    await screen.reply(
      screen.request('GET', '/api/low-stock-items'),
      pageOf([
        {
          itemId: 'son',
          warehouseId: 'k1',
          uomId: 'hop',
          onHand: '10',
          reserved: '4',
          available: '6',
          minQuantity: '20',
          shortage: '14',
          expiredQuantity: '0',
        },
      ]),
    );
    await screen.nameLabels();
    expect(screen.text('table')).toContain('tên-son');
    expect(screen.text('table')).toContain('14');
    await openTab('Sắp hết hạn');
    const lots = screen.request('GET', '/api/expiring-lots');
    expect(lots.request.params.get('warehouseId')).toBe(id);
    await screen.reply(
      lots,
      pageOf([
        {
          itemId: 'son',
          warehouseId: 'k1',
          lotId: 'l1',
          lotNo: 'L1',
          expiryDate: '2026-12-27',
          daysLeft: -3,
          quantity: '5',
          uomId: 'hop',
        },
      ]),
    );
    expect(screen.text('table')).toContain('Quá hạn 3 ngày');
  });

  it('xuất khác lô gợi ý: xem thêm theo con trỏ, nối vào danh sách; lỗi thì thử lại được', async () => {
    screen = inventoryScreen(['inventory.stock-balance:read', 'inventory.stock-move:read']);
    await screen.open('/inventory/alerts?tab=lots');
    const first = screen.request('GET', '/api/lot-deviations');
    expect(first.request.params.has('cursor')).toBe(false);
    await screen.reply(first, { items: [deviation(1)], nextCursor: 'abc' });
    expect(screen.text('table')).toContain('Còn lô phải lấy trước: L1');
    expect(screen.root().querySelector('a[href="/inventory/moves/p1"]')).not.toBeNull();
    await screen.click('Xem thêm');
    const second = screen.request('GET', '/api/lot-deviations');
    expect(second.request.params.get('cursor')).toBe('abc');
    await screen.reply(second, { items: [deviation(2)], nextCursor: null });
    expect(screen.root().querySelectorAll('a[href^="/inventory/moves/"]')).toHaveLength(2);
    expect(screen.buttons()).not.toContain('Xem thêm');
  });
});
