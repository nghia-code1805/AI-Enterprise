import type { BinTransferCreateRequest, StockLocationBalanceView } from '@api/generated';
import { pageOf, pick } from '@core/testing/forms';
import type { Screen } from '@core/testing/screen';
import {
  cell,
  cellText,
  choose,
  inventoryScreen,
  pickItem,
  scan,
  scanAnswer,
  scanBin,
  scanMatch,
} from '../common/inventory-screen';

const GRID = 'Hàng cần chuyển';
const KEEPER = [
  'inventory.bin-transfer:read',
  'inventory.bin-transfer:create',
  'inventory.stock-balance:read',
  'masterdata.location:read',
];

const place = (locationId: string | null, lotNo: string | null, quantity: string): StockLocationBalanceView =>
  ({
    itemId: 'son',
    warehouseId: 'k1',
    locationId,
    lotId: lotNo,
    lotNo,
    expiryDate: null,
    quantity,
    baseUomId: 'hop',
  }) as StockLocationBalanceView;

describe('màn hình chuyển ô', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  /** Chọn kho k1 và mặt hàng sơn, trả lời các chỗ đang để. */
  async function openForm(places: readonly StockLocationBalanceView[]): Promise<void> {
    screen = inventoryScreen(KEEPER);
    await screen.open('/inventory/bin-transfers/new');
    await pick(screen, 'Kho', '/api/warehouses', [{ id: 'k1', code: 'K1', name: 'Kho chính' }]);
    await pickItem(screen, cell(screen, GRID, 0, 'itemId'), 'son', 'hop');
    const asked = screen.request('GET', '/api/stock-location-balances');
    expect(asked.request.params.get('warehouseId')).toBe('k1');
    expect(asked.request.params.get('itemId')).toBe('son');
    await screen.reply(asked, pageOf(places));
    await screen.nameLabels();
  }
  const suggest = async (locationId: string, locationCode: string) =>
    screen.reply(screen.request('GET', '/api/put-away-suggestions'), [
      { locationId, locationCode, reason: 'SAME_LOT' },
    ]);

  it('hàng nằm một chỗ thì điền sẵn chỗ và số đang có, nhắc ô nên cất, gửi đúng ô đi và số lô', async () => {
    await openForm([place(null, 'L1', '30')]);
    await suggest('o2', 'A-02');
    expect(cellText(screen, GRID, 0, 'place')).toContain('Chưa xếp ô · lô L1 · có 30');
    expect(cell(screen, GRID, 0, 'quantity').value).toBe('30');
    expect(cellText(screen, GRID, 0, 'toLocationId')).toContain('Nên cất vào A-02 (đang có cùng lô).');
    await screen.click('Chuyển ô');
    // Chưa xếp ô sang chưa xếp ô thì không phải là chuyển.
    expect(screen.pending('/api/bin-transfers')).toHaveLength(0);
    expect(cellText(screen, GRID, 0, 'toLocationId')).toContain('Chọn ô khác với chỗ hàng đang nằm.');
    const to = cell(screen, GRID, 0, 'toLocationId');
    to.focus();
    await screen.type(to, 'A-');
    await new Promise((resolve) => setTimeout(resolve, 320));
    await screen.reply(screen.request('GET', '/api/locations'), pageOf([{ id: 'o2', code: 'A-02', name: 'Ô 2' }]));
    to.closest('mep-lookup')?.querySelector<HTMLElement>('[role="option"]')?.click();
    await screen.settle();
    await screen.type(cell(screen, GRID, 0, 'quantity'), '12');
    await screen.click('Chuyển ô');
    const post = screen.request('POST', '/api/bin-transfers');
    expect(post.request.body as BinTransferCreateRequest).toEqual({
      warehouseId: 'k1',
      note: null,
      lines: [{ itemId: 'son', uomId: 'hop', lotNo: 'L1', fromLocationId: null, toLocationId: 'o2', quantity: '12' }],
    });
    await screen.reply(post, [{}], 1, 201);
    expect(screen.notifier.infos).toContain('Đã chuyển ô');
  });

  it('nhiều chỗ thì tự chọn; đưa về "chưa xếp ô" được; quá số ở chỗ đó thì nhắc', async () => {
    await openForm([place('o1', 'L1', '30'), place('o1', 'L2', '5')]);
    expect(cell(screen, GRID, 0, 'place').value).toBe('');
    await choose(screen, cell(screen, GRID, 0, 'place'), 'o1|L2');
    await suggest('o1', 'A-01');
    expect(cell(screen, GRID, 0, 'quantity').value).toBe('5');
    expect(cellText(screen, GRID, 0, 'toLocationId')).toContain('Để trống là đưa về');
    await screen.type(cell(screen, GRID, 0, 'quantity'), '6');
    expect(cellText(screen, GRID, 0, 'quantity')).toContain('Chỗ này chỉ có 5.');
    await screen.click('Chuyển ô');
    const post = screen.request('POST', '/api/bin-transfers');
    expect((post.request.body as BinTransferCreateRequest).lines[0]).toMatchObject({
      fromLocationId: 'o1',
      toLocationId: null,
      lotNo: 'L2',
    });
    await screen.problem(post, 409, 'MEP-INV-BIN-TRANSFER-CONFLICT', [
      { field: 'lines[0].quantity', message: 'Phiếu chờ duyệt đã chọn 2' },
    ]);
    expect(cellText(screen, GRID, 0, 'quantity')).toContain('Phiếu chờ duyệt đã chọn 2');
  });

  it('quét: tem ô chọn luôn kho và nơi cất, quét hàng cộng từng đơn vị chứ không điền cả số đang có', async () => {
    const paint = scanMatch({ itemId: 'son', itemCode: 'SON', itemName: 'Sơn', uomId: 'hop', uomName: 'Hộp' });
    const answerItem = async (places: readonly StockLocationBalanceView[]) => {
      await screen.reply(screen.request('GET', '/api/stock-location-balances'), pageOf(places));
      await screen.reply(screen.request('GET', '/api/items/son'), { id: 'son', baseUomId: 'hop' });
      await screen.reply(screen.request('GET', '/api/items/son/uom-conversions'), pageOf([]));
      await screen.nameLabels();
    };
    screen = inventoryScreen(KEEPER);
    await screen.open('/inventory/bin-transfers/new');
    await scan(screen, [paint]);
    expect(scanAnswer(screen)).toContain('Quét tem ô hoặc chọn kho trước');
    await scan(screen, [scanBin('o2', 'A-02', 'k1')]);
    await screen.nameLabels();
    expect(screen.field('Kho').value).toBe('tên-k1');
    expect(screen.text('[data-testid="scan-place"]')).toContain('Cất vào ô A-02');
    await scan(screen, [paint]);
    await answerItem([place(null, null, '30'), place('o2', null, '5')]);
    await scan(screen, [paint]);
    expect(screen.root().querySelectorAll('td[data-field="quantity"]')).toHaveLength(1);
    expect(cell(screen, GRID, 0, 'quantity').value).toBe('2');
    await scan(screen, [scanBin('o9', 'C-09', 'k2')]);
    expect(scanAnswer(screen)).toContain('không phải kho đang chuyển');
    await screen.click('Chuyển ô');
    expect((screen.request('POST', '/api/bin-transfers').request.body as BinTransferCreateRequest).lines).toEqual([
      { itemId: 'son', uomId: 'hop', lotNo: null, fromLocationId: null, toLocationId: 'o2', quantity: '2' },
    ]);
  });

  it('kho không còn mặt hàng thì nói ngay ở dòng', async () => {
    await openForm([]);
    expect(cellText(screen, GRID, 0, 'place')).toContain('Kho không còn mặt hàng này.');
  });

  it('danh sách lọc theo kho; người chỉ xem không có nút chuyển', async () => {
    const id = '01900000-0000-7000-8000-000000000001';
    screen = inventoryScreen(['inventory.bin-transfer:read']);
    await screen.open(`/inventory/bin-transfers?warehouseId=${id}&itemId=sai`);
    const list = screen.request('GET', '/api/bin-transfers');
    expect(list.request.params.get('warehouseId')).toBe(id);
    expect(list.request.params.has('itemId')).toBe(false);
    await screen.reply(
      list,
      pageOf([
        {
          id: 'c1',
          createdAt: '2026-12-30T02:00:00Z',
          createdBy: 'lan',
          itemId: 'son',
          warehouseId: 'k1',
          lotNo: 'L1',
          fromLocationId: null,
          toLocationId: 'o2',
          quantity: '12',
          baseUomId: 'hop',
          note: null,
        },
      ]),
    );
    await screen.nameLabels();
    expect(screen.text('table')).toContain('Chưa xếp ô');
    expect(screen.text('table')).toContain('tên-o2');
    expect(screen.root().querySelector('a[href$="/new"]')).toBeNull();
  });
});
