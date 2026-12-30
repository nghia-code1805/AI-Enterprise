import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import type { StockMoveSummaryView, StockWorkItemView } from '@api/generated';
import { pageOf } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { lastYear, vietnamToday } from '@shared/dates';
import { provideMepUi } from '@ui';
import { INVENTORY_ROUTES } from '../inventory.routes';
import { daysLate } from './work-page';

const WAREHOUSE = '00000000-0000-7000-8000-0000000000b1';

const item = (extra: Partial<StockWorkItemView> = {}): StockWorkItemView => ({
  sourceDocType: 'PURCHASE_ORDER',
  sourceDocId: 'dm1',
  sourceDocNo: 'DMH-2026-000012',
  moveType: 'PURCHASE',
  direction: 'RECEIPT',
  warehouseId: 'kho1',
  partnerType: 'SUPPLIER',
  partnerId: 'ncc1',
  dueOn: null,
  openLines: 4,
  moves: [],
  ...extra,
});
const waiting: StockMoveSummaryView = {
  id: 'p1',
  docNo: null,
  docDate: '2026-12-29',
  direction: 'ISSUE',
  moveType: 'SALES',
  status: 'PENDING_APPROVAL',
  orgUnitId: 'cn1',
  warehouseId: 'kho1',
  toWarehouseId: null,
  partnerType: 'CUSTOMER',
  partnerId: 'kh1',
  sourceDocType: 'SALES_ORDER',
  sourceDocId: 'db1',
  reversalOfId: null,
  summary: 'Xuất bán theo DBH-2026-000123',
  createdBy: 'lan',
};

describe('việc của kho', () => {
  let screen: Screen;

  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    screen = new Screen(
      [{ path: 'inventory', children: INVENTORY_ROUTES }],
      ['inventory.stock-move:create'],
      [provideMepUi()],
    );
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  /** Trả lời cả hai request của trang, và đưa lại tham số của chúng. */
  async function answer(items: StockWorkItemView[], moves = [waiting], total = moves.length, more = false) {
    const waitingRequest = screen.request('GET', '/api/stock-moves');
    const workRequest = screen.request('GET', '/api/stock-work');
    await screen.reply(waitingRequest, pageOf(moves, total));
    await screen.reply(workRequest, { items, more });
    await screen.nameLabels();
    return { moves: waitingRequest.request.params, work: workRequest.request.params };
  }

  it('daysLate: đúng ngày hẹn hoặc không hẹn thì chưa trễ', () => {
    expect(daysLate(null, '2026-12-30')).toBe(0);
    expect(daysLate('2026-12-30', '2026-12-30')).toBe(0);
    expect(daysLate('2026-12-31', '2026-12-30')).toBe(0);
    expect(daysLate('2026-12-28', '2026-12-30')).toBe(2);
    expect(daysLate('2026-02-28', '2026-03-01')).toBe(1);
  });

  it('ba khối; bấm lập phiếu thì mang đủ loại, id chứng từ và loại phiếu', async () => {
    await screen.open('/inventory/work');
    const { moves } = await answer([
      item({ dueOn: '2020-01-01' }),
      item({
        sourceDocType: 'SALES_ORDER',
        sourceDocId: 'db2',
        sourceDocNo: 'DBH-9',
        moveType: 'SALES',
        direction: 'ISSUE',
      }),
    ]);
    expect(moves.get('status')).toBe('PENDING_APPROVAL');
    expect(moves.get('from')).toBe(lastYear().from);
    const text = screen.text();
    expect(text).toContain('Chờ xác nhận (1)');
    expect(text).toContain('Xuất bán theo DBH-2026-000123');
    expect(text).toContain('Người lập: tên-lan');
    expect(text).toContain('Chờ nhận (1)');
    expect(text).toMatch(/Trễ \d+ ngày/);
    expect(text).toContain('Chờ giao (1)');
    const links = Array.from(screen.root().querySelectorAll('.mep-work-action a')).map((a) => a.getAttribute('href'));
    expect(links).toEqual([
      '/inventory/moves/new?sourceDocType=PURCHASE_ORDER&sourceDocId=dm1&moveType=PURCHASE',
      '/inventory/moves/new?sourceDocType=SALES_ORDER&sourceDocId=db2&moveType=SALES',
    ]);
  });

  it('chứng từ đang có phiếu dở thì nêu phiếu và người lập; loại chưa có màn hình thì không có nút lập', async () => {
    await screen.open('/inventory/work');
    await answer(
      [
        item({ dueOn: vietnamToday(), moves: [{ id: 'p9', status: 'DRAFT', createdBy: 'minh' }] }),
        item({ sourceDocType: 'PRODUCTION_ORDER', sourceDocId: 'lsx1', moveType: 'PRODUCTION_RECEIPT' }),
      ],
      [],
      0,
      true,
    );
    const [first, second] = Array.from(screen.root().querySelectorAll('.mep-work-action')).map((cell) =>
      cell.textContent.replace(/\s+/g, ' ').trim(),
    );
    expect(first).toBe('Phiếu nháp của tên-minhLập thêm');
    expect(second).toBe('');
    expect(screen.text()).toContain('Không có phiếu nào chờ xác nhận');
    expect(screen.text()).toContain('chưa hiện hết');
  });

  it('lọc theo kho trên địa chỉ trang; giá trị lạ thì bỏ', async () => {
    await screen.open(`/inventory/work?warehouseId=${WAREHOUSE}`);
    const asked = await answer([], [waiting], 150);
    expect(asked.work.get('warehouseId')).toBe(WAREHOUSE);
    expect(asked.moves.get('warehouseId')).toBe(WAREHOUSE);
    expect(screen.root().querySelector('section p a')?.getAttribute('href')).toBe(
      `/inventory/moves?status=PENDING_APPROVAL&warehouseId=${WAREHOUSE}`,
    );
    await TestBed.inject(Router).navigateByUrl('/inventory/work?warehouseId=la');
    await screen.settle();
    expect(screen.request('GET', '/api/stock-work').request.params.has('warehouseId')).toBe(false);
  });

  it('đơn mua đổi thì tự tải lại một lần; tải lỗi thì giữ danh sách cũ và mời thử lại', async () => {
    await screen.open('/inventory/work');
    await answer([item()]);
    screen.change('pur.purchase_order', ['dm1']);
    screen.change('inv.stock_move', ['p1']);
    await new Promise((resolve) => setTimeout(resolve, 350));
    await screen.problem(screen.request('GET', '/api/stock-work'), 500, 'MEP-API-INTERNAL');
    expect(screen.text()).toContain('Chưa tải được việc của kho');
    expect(screen.text()).toContain('DMH-2026-000012');
    await screen.click('Thử lại');
    await answer([]);
    expect(screen.text()).not.toContain('Chưa tải được');
    expect(screen.text()).toContain('Không có hàng nào đang chờ nhập');
  });
});
