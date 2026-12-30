import type { PriceListView } from '@api/generated';
import { linkTo } from '@core/testing/documents';
import { pageOf, pick } from '@core/testing/forms';
import type { Screen } from '@core/testing/screen';
import { salesScreen } from '../common/sales-screen';

const ID = '01900000-0000-7000-8000-000000000001';
const URL = `/api/price-lists/${ID}`;
const MANAGER = ['sales.price-list:read', 'sales.price-list:create', 'sales.price-list:update'];

const priceList = (extra: Partial<PriceListView> = {}): PriceListView => ({
  id: ID,
  code: 'BG-2026',
  name: 'Giá chung 2026',
  customerId: null,
  validFrom: '2026-01-01',
  validTo: null,
  status: 'ACTIVE',
  lines: [
    { id: 'l1', lineNo: 1, itemId: 'ghe', uomId: 'cai', unitPrice: '100000' },
    { id: 'l2', lineNo: 2, itemId: 'ban', uomId: 'cai', unitPrice: '1500000' },
  ],
  version: 3,
  ...extra,
});

describe('màn hình bảng giá', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  const cell = (row: number, field: string) =>
    screen
      .root()
      .querySelector<HTMLInputElement>(`td[data-row="${String(row)}"][data-field="${field}"] :is(input, select)`)!;

  async function openPage(view = priceList(), permissions: readonly string[] = MANAGER): Promise<void> {
    screen = salesScreen(permissions);
    await screen.open(`/sales/price-lists/${ID}`);
    await screen.reply(screen.request('GET', URL), view, 3);
    await screen.nameLabels();
  }

  it('danh sách: bảng không có khách hàng ghi "Mọi khách hàng"; giá trị lạ trên địa chỉ bị bỏ', async () => {
    screen = salesScreen(MANAGER);
    await screen.open('/sales/price-lists?status=LA&customerId=x&q=2026');
    const list = screen.request('GET', '/api/price-lists');
    expect(list.request.params.has('status')).toBe(false);
    expect(list.request.params.has('customerId')).toBe(false);
    expect(list.request.params.get('q')).toBe('2026');
    await screen.reply(list, pageOf([priceList()]));
    expect(linkTo(screen, 'BG-2026')).toBe(`/sales/price-lists/${ID}`);
    expect(screen.text('tbody')).toContain('Mọi khách hàng');
  });

  it('sửa: chỉ tải đơn vị tính của dòng người dùng tới, gửi If-Match và cả bộ dòng, không gửi mã', async () => {
    await openPage();
    await screen.click('Sửa');
    await screen.nameLabels();
    expect(screen.pending('/api/items/ghe')).toHaveLength(0);
    // Chưa tải danh sách đơn vị thì ô vẫn hiện đúng tên đơn vị đang chọn.
    expect(cell(1, 'uomId').querySelector('option:checked')?.textContent).toBe('tên-cai');
    cell(1, 'unitPrice').dispatchEvent(new Event('focusin', { bubbles: true }));
    expect(screen.pending('/api/items/ban')).toHaveLength(1);
    expect(screen.pending('/api/items/ghe')).toHaveLength(0);
    await screen.type(cell(1, 'unitPrice'), '1.600.000');
    await screen.click('+ Thêm dòng');
    await screen.click('Lưu');
    const put = screen.request('PUT', URL);
    expect(put.request.headers.get('If-Match')).toBe('"3"');
    expect(put.request.body).toEqual({
      name: 'Giá chung 2026',
      customerId: null,
      validFrom: '2026-01-01',
      validTo: null,
      lines: [
        { itemId: 'ghe', uomId: 'cai', unitPrice: '100000' },
        { itemId: 'ban', uomId: 'cai', unitPrice: '1600000' },
      ],
    });
    await screen.reply(put, priceList({ version: 4 }), 4);
    expect(screen.notifier.infos).toContain('Đã lưu bảng giá');
    expect(screen.buttons()).toContain('Sửa');
  });

  it('lập mới: mã trùng báo ngay ở ô mã; dòng thiếu giá thì chưa gửi', async () => {
    screen = salesScreen(MANAGER);
    await screen.open('/sales/price-lists/new');
    await screen.type(screen.field('Mã bảng giá'), 'BG-2027');
    await screen.type(screen.field('Tên'), 'Giá chung 2027');
    await pick(screen, 'Mặt hàng, dòng 1', '/api/items', [
      { id: 'ghe', code: 'GHE', name: 'Ghế', itemType: 'FINISHED_GOOD' },
    ]);
    await screen.reply(screen.request('GET', '/api/items/ghe'), { id: 'ghe', baseUomId: 'cai' });
    await screen.reply(screen.request('GET', '/api/items/ghe/uom-conversions'), pageOf([]));
    await screen.nameLabels();
    await screen.click('Lưu');
    expect(screen.pending('/api/price-lists')).toHaveLength(0);
    await screen.type(cell(0, 'unitPrice'), '100.000');
    await screen.click('Lưu');
    const post = screen.request('POST', '/api/price-lists');
    expect(post.request.body).toMatchObject({ code: 'BG-2027', customerId: null, validTo: null });
    await screen.problem(post, 409, 'MEP-SAL-PRICE-LIST-CODE-TAKEN');
    expect(screen.field('Mã bảng giá').getAttribute('aria-invalid')).toBe('true');
  });

  it('chép thành bảng mới: giữ khách hàng và các dòng, để trống mã, tên và ngày kết thúc', async () => {
    await openPage(priceList({ customerId: 'k1', validTo: '2026-12-31' }));
    expect(linkTo(screen, 'Chép thành bảng mới')).toBe(`/sales/price-lists/new?from=${ID}`);
    await screen.go(`/sales/price-lists/new?from=${ID}`);
    await screen.reply(screen.request('GET', URL), priceList({ customerId: 'k1', validTo: '2026-12-31' }), 3);
    await screen.nameLabels();
    expect(screen.field('Mã bảng giá').value).toBe('');
    expect(screen.field('Tên').value).toBe('');
    expect(screen.field('Hiệu lực đến').value).toBe('');
    expect(screen.field('Khách hàng').value).toBe('tên-k1');
    expect(cell(1, 'unitPrice').value).toBe('1.500.000');
  });

  it('ngừng dùng thì hỏi, nói rõ hậu quả rồi gửi If-Match', async () => {
    await openPage();
    await screen.click('Ngừng dùng');
    expect(screen.notifier.questions[0]?.message).toContain('không lấy giá ở bảng này nữa');
    const post = screen.request('POST', `${URL}/deactivate`);
    expect(post.request.headers.get('If-Match')).toBe('"3"');
    await screen.reply(post, priceList({ status: 'INACTIVE', version: 4 }), 4);
    expect(screen.buttons()).toContain('Dùng lại');
  });

  it('bảng dài có ô tìm theo tên mặt hàng, không xét dấu', async () => {
    const lines = Array.from({ length: 25 }, (_, n) => ({
      id: `l${String(n)}`,
      lineNo: n + 1,
      itemId: n === 7 ? 'tủ-gỗ' : `hang-${String(n)}`,
      uomId: 'cai',
      unitPrice: '1000',
    }));
    await openPage(priceList({ lines }));
    const search = screen.root().querySelector<HTMLInputElement>('mep-filter-bar input')!;
    await screen.type(search, 'tu go');
    await new Promise((resolve) => setTimeout(resolve, 320));
    await screen.settle();
    expect(screen.root().querySelectorAll('tbody tr')).toHaveLength(1);
    expect(screen.text('tbody')).toContain('tên-tủ-gỗ');
  });

  it('nhân viên bán hàng chỉ xem', async () => {
    await openPage(priceList(), ['sales.price-list:read']);
    expect(screen.buttons()).toEqual([]);
    expect(linkTo(screen, 'Chép thành bảng mới')).toBeNull();
  });
});
