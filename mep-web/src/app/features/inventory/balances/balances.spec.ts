import type { StockBalanceView, StockLocationBalanceView } from '@api/generated';
import { pageOf } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { provideMepUi } from '@ui';
import { scan, scanBin, scanMatch } from '../common/inventory-screen';
import { INVENTORY_ROUTES } from '../inventory.routes';

const WAREHOUSE = '00000000-0000-7000-8000-0000000000b1';
const LOCATION = '00000000-0000-7000-8000-0000000000c1';
const LOT = '00000000-0000-7000-8000-0000000000d1';
const balance: StockBalanceView = {
  itemId: 'son',
  warehouseId: 'kho1',
  baseUomId: 'hop',
  quantity: '130',
  reservedQuantity: '30',
  availableQuantity: '100',
  value: '1300000',
  lastMoveAt: null,
};
const place: StockLocationBalanceView = {
  itemId: 'son',
  warehouseId: 'kho1',
  locationId: null,
  lotId: 'l1',
  lotNo: 'L-07',
  expiryDate: '2027-12-31',
  serial: false,
  baseUomId: 'hop',
  quantity: '30',
};

describe('tồn kho', () => {
  let screen: Screen;

  function start(...more: string[]): void {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    screen = new Screen(
      [{ path: 'inventory', children: INVENTORY_ROUTES }],
      ['inventory.stock-balance:read', ...more],
      [provideMepUi()],
    );
  }
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  const cells = () =>
    Array.from(screen.root().querySelectorAll('tbody tr:first-child td')).map((cell) => cell.textContent.trim());

  it('theo kho: có tồn, đang giữ, còn dùng được; cột giá trị chỉ có khi xem được giá vốn', async () => {
    start();
    await screen.open('/inventory/balances?q=son');
    const list = screen.request('GET', '/api/stock-balances');
    expect(list.request.params.get('q')).toBe('son');
    await screen.reply(list, pageOf([{ ...balance, value: null }]));
    await screen.nameLabels();
    expect(cells()).toEqual(['tên-son', 'tên-kho1', 'tên-hop', '130', '30', '100', '—']);
    expect(screen.text('thead')).not.toContain('Giá trị');
    screen.dispose();

    start('inventory.cost:read');
    await screen.open('/inventory/balances');
    await screen.reply(screen.request('GET', '/api/stock-balances'), pageOf([balance]));
    expect(screen.text('tbody tr')).toContain('1.300.000');
  });

  it('chuyển sang theo ô và lô thì giữ chữ đang tìm và kho, bỏ số trang', async () => {
    start();
    await screen.open(`/inventory/balances?q=son&warehouseId=${WAREHOUSE}&page=3`);
    await screen.reply(screen.request('GET', '/api/stock-balances'), pageOf([balance]));
    await screen.click('Theo ô và lô');
    const list = screen.request('GET', '/api/stock-location-balances');
    expect(list.request.params.get('q')).toBe('son');
    expect(list.request.params.get('warehouseId')).toBe(WAREHOUSE);
    expect(list.request.params.get('page')).toBe('0');
    await screen.reply(list, pageOf([place]));
    await screen.nameLabels();
    expect(cells()).toEqual(['tên-son', 'tên-kho1', 'Chưa xếp ô', 'L-07', '31/12/2027', 'tên-hop', '30']);
  });

  it('quét tem ô, tem lô thì xem đúng ô, đúng lô đó; bỏ các bộ lọc cũ', async () => {
    start();
    await screen.open(`/inventory/balances?q=thep&warehouseId=${WAREHOUSE}`);
    await screen.reply(screen.request('GET', '/api/stock-balances'), pageOf([balance]));
    await scan(screen, [scanBin(LOCATION, 'A-01')]);
    let list = screen.request('GET', '/api/stock-location-balances');
    expect(list.request.params.get('locationId')).toBe(LOCATION);
    expect(list.request.params.has('q')).toBe(false);
    expect(list.request.params.has('warehouseId')).toBe(false);
    await screen.reply(list, pageOf([place]));
    await screen.nameLabels();
    expect(screen.text('[data-testid="balance-scanned"]')).toBe(`Chỉ xem ô tên-${LOCATION}.`);

    await scan(screen, [scanMatch({ kind: 'LOT', itemCode: 'SON', lotId: LOT, lotNo: 'L-07' })]);
    list = screen.request('GET', '/api/stock-location-balances');
    expect(list.request.params.get('lotId')).toBe(LOT);
    expect(list.request.params.get('q')).toBe('SON');
    expect(list.request.params.has('locationId')).toBe(false);
    await screen.reply(list, pageOf([place]));
    await screen.click('Theo kho');
    expect(screen.request('GET', '/api/stock-balances').request.params.has('lotId')).toBe(false);
  });
});
