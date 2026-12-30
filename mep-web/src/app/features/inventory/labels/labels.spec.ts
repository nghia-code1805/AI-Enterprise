import { TestRequest } from '@angular/common/http/testing';
import { pageOf, pick, select } from '@core/testing/forms';
import type { Screen } from '@core/testing/screen';
import { cell, inventoryScreen, pickItem } from '../common/inventory-screen';

const URL_LABELS = '/api/stock-labels';
const BUTTON = 'Tải tem (PDF)';
const MOVE = '01900000-0000-7000-8000-000000000001';

describe('màn hình in tem', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });
  async function openPage(url = '/inventory/labels'): Promise<void> {
    screen = inventoryScreen(['inventory.stock-balance:read', 'inventory.stock-move:read']);
    await screen.open(url);
  }
  const query = ({ request }: TestRequest) =>
    Object.fromEntries(request.params.keys().map((key) => [key, request.params.getAll(key)]));

  it('theo mặt hàng: chưa chọn thì nói thiếu gì, nút bấm lại được; gửi khổ tem và số bản', async () => {
    await openPage();
    await screen.click(BUTTON);
    expect(screen.text('[role="alert"]')).toBe('Chọn ít nhất một mặt hàng.');
    expect(screen.pending(URL_LABELS)).toHaveLength(0);
    await pickItem(screen, cell(screen, 'Mặt hàng cần in', 0, 'itemId'), 'son', null);
    await select(screen, 'Khổ tem', 'A4_24');
    await screen.type(screen.field('Số bản mỗi tem'), '3');
    await screen.click(BUTTON);
    expect(query(screen.request('GET', URL_LABELS))).toEqual({ itemIds: ['son'], size: ['A4_24'], copies: ['3'] });
  });

  it('theo lô: chỉ in lô đã tích', async () => {
    await openPage();
    await select(screen, 'In tem cho', 'LOTS');
    await pick(screen, 'Mặt hàng', '/api/items', [{ id: 'son', code: 'SON', name: 'Sơn', itemType: 'MERCHANDISE' }]);
    await screen.reply(
      screen.request('GET', '/api/lots'),
      pageOf([
        { id: 'l1', itemId: 'son', kind: 'LOT', lotNo: 'L1', expiryDate: '2027-01-31', manufacturedOn: null },
        { id: 'l2', itemId: 'son', kind: 'LOT', lotNo: 'L2', expiryDate: null, manufacturedOn: null },
      ]),
    );
    expect(screen.text('mep-line-grid')).toContain('31/01/2027');
    await screen.click(BUTTON);
    expect(screen.text('[role="alert"]')).toContain('tích ít nhất một lô');
    cell(screen, 'Lô cần in', 1, 'chosen').click();
    await screen.settle();
    await screen.click(BUTTON);
    expect(query(screen.request('GET', URL_LABELS))).toMatchObject({ lotIds: ['l2'], size: ['ROLL_50X30'] });
  });

  it('theo ô của kho: phải chọn kho; số bản sai thì chưa gửi', async () => {
    await openPage();
    await select(screen, 'In tem cho', 'LOCATIONS');
    await screen.click(BUTTON);
    expect(screen.text('[role="alert"]')).toBe('Chọn kho.');
    await pick(screen, 'Kho', '/api/warehouses', [{ id: 'k1', code: 'K1', name: 'Kho chính' }]);
    await screen.type(screen.field('Số bản mỗi tem'), '101');
    await screen.click(BUTTON);
    expect(screen.pending(URL_LABELS)).toHaveLength(0);
    await screen.type(screen.field('Số bản mỗi tem'), '1');
    await screen.click(BUTTON);
    expect(query(screen.request('GET', URL_LABELS))).toMatchObject({ warehouseId: ['k1'], copies: ['1'] });
  });

  it('mở từ phiếu nhập: in mọi lô của phiếu đó', async () => {
    await openPage(`/inventory/labels?stockMoveId=${MOVE}`);
    expect(screen.text()).toContain('In cho mọi lô, serial của Phiếu nhập kho');
    await screen.click(BUTTON);
    expect(query(screen.request('GET', URL_LABELS))).toMatchObject({ stockMoveId: [MOVE] });
  });
});
