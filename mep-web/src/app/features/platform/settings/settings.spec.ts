import { Screen } from '@core/testing/screen';
import { provideMepUi } from '@ui';
import { PLATFORM_ROUTES } from '../platform.routes';

const EXCEPTION = '/api/tenant-settings/separation.director-exception.enabled';
const exception = (value: string, version: number | null) => ({
  key: 'separation.director-exception.enabled',
  value,
  isDefault: version === null,
  description: 'x',
  version,
});

describe('màn hình cài đặt', () => {
  let screen: Screen;
  async function open(...permissions: string[]): Promise<void> {
    screen = new Screen([{ path: 'platform', children: PLATFORM_ROUTES }], permissions, [provideMepUi()]);
    await screen.open('/platform/settings');
  }

  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  it('chỉ thấy nhóm có quyền xem; không có quyền sửa thì không có nút', async () => {
    await open('sales.setting:read');
    await screen.reply(screen.request('GET', '/api/sales-settings'), { maxDiscountPercent: '7.5000' }, 0);
    expect(Array.from(screen.root().querySelectorAll('h2')).map((h) => h.textContent)).toEqual(['Bán hàng']);
    expect(screen.text('mep-percent-setting')).toContain('7,5%');
    expect(screen.buttons()).not.toContain('Sửa');
  });

  it('bật ngoại lệ lần đầu không gửi If-Match, lần sau thì có', async () => {
    await open('platform.tenant-setting:read', 'platform.tenant-setting:update');
    await screen.reply(screen.request('GET', EXCEPTION), exception('false', null));
    expect(screen.text('mep-director-exception-setting')).toContain('Đang tắt');
    await screen.click('Bật');
    expect(screen.notifier.questions[0]?.title).toBe('Bật ngoại lệ của Giám đốc?');
    const first = screen.request('PUT', EXCEPTION);
    expect(first.request.headers.has('If-Match')).toBe(false);
    expect(first.request.body).toEqual({ value: 'true' });
    await screen.reply(first, exception('true', 0), 0);
    expect(screen.text('mep-director-exception-setting')).toContain('Đang bật');
    await screen.click('Tắt');
    expect(screen.request('PUT', EXCEPTION).request.headers.get('If-Match')).toBe('"0"');
  });

  it('sửa phần trăm: ngoài khoảng thì không gửi; lỗi của lõi vào đúng ô', async () => {
    await open('purchasing.setting:read', 'purchasing.setting:update');
    await screen.reply(screen.request('GET', '/api/purchasing-settings'), { priceTolerancePercent: '0.0000' }, 0);
    await screen.click('Sửa');
    const field = screen.field('Dung sai');
    await screen.type(field, '101');
    await screen.click('Lưu');
    screen.http.expectNone((r) => r.method === 'PUT');
    await screen.type(field, '2,5');
    await screen.click('Lưu');
    const put = screen.request('PUT', '/api/purchasing-settings');
    expect(put.request.headers.get('If-Match')).toBe('"0"');
    expect(put.request.body).toEqual({ priceTolerancePercent: '2.5' });
    await screen.problem(put, 400, 'MEP-API-VALIDATION', [{ field: 'priceTolerancePercent', message: 'Sai mức' }]);
    expect(screen.text('mep-field')).toContain('Sai mức');
    await screen.click('Lưu');
    await screen.reply(screen.request('PUT', '/api/purchasing-settings'), { priceTolerancePercent: '2.5000' }, 1);
    expect(screen.root().querySelector('form')).toBeNull();
    expect(screen.text('mep-percent-setting')).toContain('2,5%');
  });
});
