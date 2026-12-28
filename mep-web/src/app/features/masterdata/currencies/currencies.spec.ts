import type { CurrencyView, ExchangeRateView } from '@api/generated';
import { Screen } from '@core/testing/screen';
import { masterdataScreen, pageOf } from '../common/testing';

const ALL = [
  'masterdata.currency:read',
  'masterdata.currency:create',
  'masterdata.currency:update',
  'masterdata.exchange-rate:read',
  'masterdata.exchange-rate:create',
];
const usd: CurrencyView = { id: 'usd', code: 'USD', name: 'Đô la Mỹ', minorUnits: 2, status: 'ACTIVE' };
const rate = (id: string, rateDate: string, buyRate: string): ExchangeRateView => ({
  id,
  currencyId: 'usd',
  rateDate,
  buyRate,
  sellRate: '26000.0000',
  createdAt: '2026-12-28T03:00:00Z',
  createdBy: 'u1',
});

describe('màn hình ngoại tệ', () => {
  let screen: Screen;
  const rows = () =>
    Array.from(screen.root().querySelectorAll('tbody tr')).map((row) => ({
      text: row.textContent.replace(/\s+/g, ' '),
      struck: row.classList.contains('mep-row-struck'),
    }));

  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    screen = masterdataScreen(...ALL);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  async function open(rates: ExchangeRateView[], total = rates.length): Promise<void> {
    await screen.open('/masterdata/currencies/usd');
    await screen.reply(screen.request('GET', '/api/currencies/usd'), usd);
    const list = screen.request('GET', '/api/exchange-rates');
    expect(list.request.params.get('sort')).toBe('rateDate,desc');
    expect(list.request.params.get('currencyId')).toBe('usd');
    await screen.reply(list, pageOf(rates, total));
  }

  it('danh sách không có ô tìm; thêm mới đổi mã thành chữ hoa và không nhận VND', async () => {
    await screen.open('/masterdata/currencies');
    await screen.reply(screen.request('GET', '/api/currencies'), pageOf([usd]));
    expect(screen.root().querySelector('input[type=search]')).toBeNull();
    await screen.go('/masterdata/currencies/new');
    await screen.type(screen.field('Tên'), 'Euro');
    await screen.type(screen.field('Mã ngoại tệ'), 'vnd');
    await screen.click('Lưu');
    expect(screen.pending('/api/currencies')).toHaveLength(0);
    await screen.type(screen.field('Mã ngoại tệ'), 'eur');
    await screen.click('Lưu');
    expect(screen.request('POST', '/api/currencies').request.body).toEqual({
      code: 'EUR',
      name: 'Euro',
      minorUnits: 2,
    });
  });

  it('nhiều dòng cùng ngày: chỉ dòng ghi sau cùng có hiệu lực, dòng cũ gạch mờ và ghi đã thay', async () => {
    await open([
      rate('r2', '2026-12-28', '25500.0000'),
      rate('r3', '2026-12-28', '25600.0000'),
      rate('r1', '2026-12-27', '25400.0000'),
    ]);
    expect(rows().map(({ struck }) => struck)).toEqual([true, false, false]);
    expect(rows()[0]?.text).toContain('Đã thay');
    expect(rows()[1]?.text).toContain('Có hiệu lực');
  });

  it('dòng cuối trang hỏi thêm dòng đầu trang sau mới biết đã bị thay', async () => {
    const page = Array.from({ length: 20 }, (_, index) =>
      rate(`r${String(index)}`, `2026-12-${String(28 - index).padStart(2, '0')}`, '25000.0000'),
    );
    await open(page, 21);
    const next = screen.request('GET', '/api/exchange-rates');
    expect(next.request.params.get('page')).toBe('20');
    expect(next.request.params.get('size')).toBe('1');
    await screen.reply(next, pageOf([rate('mới', '2026-12-09', '25100.0000')], 21));
    expect(rows().at(-1)?.struck).toBe(true);
    expect(rows().at(-2)?.struck).toBe(false);
  });

  it('thêm tỷ giá: giá bán nhỏ hơn giá mua thì chặn ngay; lưu xong tải lại từ trang đầu', async () => {
    await open([]);
    await screen.click('Thêm tỷ giá');
    await screen.type(screen.field('Giá mua'), '25.500');
    await screen.type(screen.field('Giá bán'), '25.400');
    await screen.click('Lưu tỷ giá');
    expect(screen.text()).toContain('Giá bán không được nhỏ hơn giá mua.');
    await screen.type(screen.field('Giá bán'), '25.900,5');
    await screen.click('Lưu tỷ giá');
    const post = screen.request('POST', '/api/exchange-rates');
    expect(post.request.body).toMatchObject({ currencyId: 'usd', buyRate: '25500', sellRate: '25900.5' });
    await screen.reply(post, rate('r1', '2026-12-28', '25500.0000'), 0, 201);
    expect(screen.buttons()).toContain('Thêm tỷ giá');
    screen.request('GET', '/api/exchange-rates');
  });
});
