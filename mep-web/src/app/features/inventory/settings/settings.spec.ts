import type { ItemWarehouseSettingView } from '@api/generated';
import { pageOf, pick } from '@core/testing/forms';
import type { Screen } from '@core/testing/screen';
import { inventoryScreen } from '../common/inventory-screen';

const POLICY = '/api/costing-policy';
const LIST = '/api/item-warehouse-settings';
const ONE = `${LIST}/k1/son`;
const KEEPER = ['inventory.item-setting:read', 'inventory.item-setting:update', 'masterdata.location:read'];

const setting = (extra: Partial<ItemWarehouseSettingView> = {}): ItemWarehouseSettingView => ({
  itemId: 'son',
  warehouseId: 'k1',
  fixedLocationId: 'o1',
  minQuantity: '20',
  expiryWarningDays: 45,
  ...extra,
});

describe('màn hình cấu hình kho', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  it('thủ kho chỉ thấy cấu hình mặt hàng; chọn kho và mặt hàng thì mở trang khai', async () => {
    screen = inventoryScreen(KEEPER);
    await screen.open('/inventory/settings');
    expect(screen.pending(POLICY)).toHaveLength(0);
    await screen.reply(screen.request('GET', LIST), pageOf([setting()]));
    await screen.nameLabels();
    expect(screen.root().querySelector('a[href="/inventory/settings/items/k1/son"]')?.textContent).toContain('tên-son');
    expect(screen.text('table')).toContain('45 ngày');
    expect(screen.text()).not.toContain('Nhập từ tệp');
    await screen.click('Khai cho mặt hàng này');
    expect(screen.pending(ONE)).toHaveLength(0);
    await pick(screen, 'Kho', '/api/warehouses', [{ id: 'k1', code: 'K1', name: 'Kho chính' }]);
    await pick(screen, 'Mặt hàng', '/api/items', [{ id: 'son', code: 'SON', name: 'Sơn', itemType: 'MERCHANDISE' }]);
    await screen.click('Khai cho mặt hàng này');
    expect(screen.pending(ONE)).toHaveLength(1);
  });

  it('chưa khai bao giờ: form trống, lưu với If-Match "0"', async () => {
    screen = inventoryScreen(KEEPER);
    await screen.open('/inventory/settings/items/k1/son');
    await screen.problem(screen.request('GET', ONE), 404, 'MEP-API-NOT-FOUND');
    expect(screen.field('Tồn tối thiểu').value).toBe('');
    await screen.type(screen.field('Tồn tối thiểu'), '20');
    await screen.type(screen.field('Báo trước hạn dùng'), '15');
    await screen.click('Lưu');
    const put = screen.request('PUT', ONE);
    expect(put.request.headers.get('If-Match')).toBe('"0"');
    expect(put.request.body).toEqual({ fixedLocationId: null, minQuantity: '20', expiryWarningDays: 15 });
    await screen.reply(put, setting(), 1);
    expect(screen.notifier.infos).toContain('Đã lưu cấu hình');
    expect(screen.pending(LIST)).toHaveLength(1);
  });

  it('đã khai: điền sẵn, lỗi của lõi về đúng ô; lỗi khác 404 thì không mở form trống', async () => {
    screen = inventoryScreen(KEEPER);
    await screen.open('/inventory/settings/items/k1/son');
    await screen.reply(screen.request('GET', ONE), setting(), 7);
    expect(screen.field('Báo trước hạn dùng').value).toBe('45');
    await screen.click('Lưu');
    const put = screen.request('PUT', ONE);
    expect(put.request.headers.get('If-Match')).toBe('"7"');
    await screen.problem(put, 422, 'MEP-INV-ITEM-SETTING-INVALID', [
      { field: 'expiryWarningDays', message: 'Mặt hàng không theo dõi hạn dùng' },
    ]);
    expect(screen.text('form')).toContain('Mặt hàng không theo dõi hạn dùng');
    screen.dispose();
    screen = inventoryScreen(KEEPER);
    await screen.open('/inventory/settings/items/k1/son');
    await screen.problem(screen.request('GET', ONE), 503, 'MEP-API-BUSY');
    expect(screen.text('[role="alert"]')).toContain('Không mở được cấu hình');
  });

  describe('phương pháp tính giá', () => {
    const CHIEF = ['inventory.costing-policy:read', 'inventory.costing-policy:update'];
    async function openPolicy(permissions = CHIEF, mfaOk = true): Promise<void> {
      screen = inventoryScreen(permissions, mfaOk);
      await screen.open('/inventory/settings');
      await screen.reply(screen.request('GET', POLICY), { method: 'MOVING_AVERAGE' }, 2);
    }

    it('hỏi lại rồi mới đổi; lõi khóa vì năm nay đã có phiếu thì nói lý do', async () => {
      await openPolicy();
      expect(screen.text('strong')).toBe('Bình quân di động');
      await screen.click('Đổi sang nhập trước xuất trước');
      expect(screen.notifier.questions[0]?.title).toBe('Đổi sang nhập trước xuất trước?');
      const put = screen.request('PUT', POLICY);
      expect(put.request.body).toEqual({ method: 'FIFO' });
      expect(put.request.headers.get('If-Match')).toBe('"2"');
      await screen.problem(put, 409, 'MEP-INV-COSTING-POLICY-LOCKED');
      expect(screen.text('mep-problem-note')).toContain('Chi tiết lỗi');
      expect(screen.text('strong')).toBe('Bình quân di động');
    });

    it('chưa xác thực hai lớp thì không hỏi, không gửi; người chỉ xem không có nút', async () => {
      await openPolicy(CHIEF, false);
      await screen.click('Đổi sang nhập trước xuất trước');
      expect(screen.notifier.questions).toHaveLength(0);
      screen.dispose();
      await openPolicy(['inventory.costing-policy:read']);
      expect(screen.buttons().some((label) => label.startsWith('Đổi sang'))).toBe(false);
    });
  });
});
