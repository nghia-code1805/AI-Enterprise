import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import type { ItemBarcodeView, ItemView, UomConversionView } from '@api/generated';
import { IDEMPOTENCY_KEY } from '@core/http';
import { Screen } from '@core/testing/screen';
import { masterdataScreen, pageOf, pick, select } from '../common/testing';

const ITEM = ['masterdata.item:read', 'masterdata.item:create', 'masterdata.item:update'];
const UNITS = ['read', 'create', 'update'].map((action) => `masterdata.uom-conversion:${action}`);
const CONVERSIONS = '/api/items/h1/uom-conversions';
const BARCODES = '/api/items/h1/barcodes';

const item = (extra: Partial<ItemView> = {}): ItemView => ({
  id: 'h1',
  code: 'GHE-01',
  name: 'Ghế G01',
  itemType: 'FINISHED_GOOD',
  baseUomId: 'cai',
  tracking: 'NONE',
  hasExpiry: false,
  shelfLifeDays: null,
  accountingGroup: 'FINISHED_GOODS',
  vatCategory: 'STANDARD',
  status: 'ACTIVE',
  ...extra,
});
const conversion = (extra: Partial<UomConversionView> = {}): UomConversionView => ({
  id: 'q1',
  itemId: 'h1',
  uomId: 'thung',
  factor: '24.000000',
  status: 'ACTIVE',
  ...extra,
});
const barcode = (extra: Partial<ItemBarcodeView> = {}): ItemBarcodeView => ({
  id: 'b1',
  itemId: 'h1',
  uomId: 'cai',
  code: '8930001',
  status: 'ACTIVE',
  ...extra,
});

describe('màn hình mặt hàng', () => {
  let screen: Screen;
  const start = (...permissions: string[]) => {
    screen = masterdataScreen(...permissions);
  };
  async function openTab(tab: string, view = item()): Promise<void> {
    await screen.open(`/masterdata/items/h1?tab=${tab}`);
    await screen.reply(screen.request('GET', '/api/items/h1'), view);
  }

  beforeEach(() => vi.spyOn(console, 'warn').mockImplementation(() => undefined));
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  it('danh sách lọc theo loại, bộ lọc nằm trên địa chỉ trang', async () => {
    start(...ITEM);
    await screen.open('/masterdata/items?itemType=TOOL&status=la');
    const list = screen.request('GET', '/api/items');
    expect(list.request.params.get('itemType')).toBe('TOOL');
    expect(list.request.params.has('status')).toBe(false);
    await screen.reply(list, pageOf([item()]));
    const type = screen.root().querySelector<HTMLSelectElement>('select[aria-label="Loại mặt hàng"]')!;
    type.value = '';
    type.dispatchEvent(new Event('change'));
    await screen.settle();
    expect(TestBed.inject(Router).url).toBe('/masterdata/items');
  });

  describe('thêm mới', () => {
    beforeEach(async () => {
      start(...ITEM);
      await screen.open('/masterdata/items/new');
    });

    it('chọn loại thì điền nhóm hạch toán; hỏi lại những gì không đổi được rồi mới gửi', async () => {
      await screen.type(screen.field('Mã mặt hàng'), 'SON-01');
      await select(screen, 'Loại', 'RAW_MATERIAL');
      expect(screen.field('Nhóm hạch toán').value).toBe('RAW_MATERIAL');
      await pick(screen, 'Đơn vị cơ sở', '/api/uoms', [{ id: 'kg', code: 'KG', name: 'Kilôgam' }]);
      await select(screen, 'Cách theo dõi', 'LOT');
      await select(screen, 'Hạn dùng', 'YES');
      await screen.type(screen.field('Số ngày hạn dùng'), '365');
      await screen.type(screen.field('Tên'), 'Sơn');
      screen.notifier.answer = null;
      await screen.click('Lưu');
      expect(screen.pending('/api/items')).toHaveLength(0);
      expect(screen.notifier.questions[0]?.message).toContain('SON-01, Nguyên vật liệu, Theo lô, có hạn dùng');
      screen.notifier.answer = { comment: null };
      await screen.click('Lưu');
      const post = screen.request('POST', '/api/items');
      expect(post.request.body).toEqual({
        code: 'SON-01',
        name: 'Sơn',
        itemType: 'RAW_MATERIAL',
        accountingGroup: 'RAW_MATERIAL',
        baseUomId: 'kg',
        tracking: 'LOT',
        hasExpiry: true,
        shelfLifeDays: 365,
        vatCategory: 'STANDARD',
      });
      await screen.reply(post, item(), 0, 201);
      expect(TestBed.inject(Router).url).toBe('/masterdata/items/h1');
    });

    it('dịch vụ: không theo dõi, không hạn dùng, chỉ còn nhóm dịch vụ', async () => {
      await select(screen, 'Loại', 'MERCHANDISE');
      await select(screen, 'Cách theo dõi', 'LOT');
      await select(screen, 'Hạn dùng', 'YES');
      await select(screen, 'Loại', 'SERVICE');
      expect(screen.field('Cách theo dõi').disabled).toBe(true);
      expect(screen.field('Cách theo dõi').value).toBe('NONE');
      expect(screen.field('Hạn dùng').value).toBe('NO');
      expect(screen.text()).not.toContain('Số ngày hạn dùng');
      const groups = Array.from(screen.field('Nhóm hạch toán').querySelectorAll('option')).map((o) => o.value);
      expect(groups).toEqual(['', 'SERVICE']);
    });
  });

  it('sửa: chỉ gửi những gì đổi được, không hỏi lại; dịch vụ không có thẻ quy đổi và mã vạch', async () => {
    start(...ITEM, ...UNITS);
    await openTab('units', item({ itemType: 'SERVICE', accountingGroup: 'SERVICE' }));
    expect(screen.root().querySelector('[role=tab]')).toBeNull();
    await screen.click('Sửa');
    await screen.type(screen.field('Tên'), 'Vận chuyển');
    await screen.click('Lưu');
    expect(screen.notifier.questions).toHaveLength(0);
    expect(screen.request('PUT', '/api/items/h1').request.body).toEqual({
      name: 'Vận chuyển',
      accountingGroup: 'SERVICE',
      vatCategory: 'STANDARD',
      shelfLifeDays: null,
      status: 'ACTIVE',
    });
  });

  describe('đơn vị quy đổi', () => {
    beforeEach(async () => {
      start(...ITEM, ...UNITS);
      await openTab('units');
      await screen.reply(screen.request('GET', CONVERSIONS), pageOf([conversion()]));
      await screen.nameLabels();
    });

    async function stopOld(): Promise<void> {
      await screen.click('Đổi hệ số');
      expect(screen.field('Hệ số').value).toBe('24');
      await screen.type(screen.field('Hệ số'), '12,5');
      await screen.click('Lưu');
      await screen.reply(screen.request('GET', `${CONVERSIONS}/q1`), conversion(), 7);
      const put = screen.request('PUT', `${CONVERSIONS}/q1`);
      expect(put.request.headers.get('If-Match')).toBe('"7"');
      expect(put.request.body).toEqual({ status: 'INACTIVE' });
      await screen.reply(put, conversion({ status: 'INACTIVE' }));
    }

    it('đọc thành câu; thẻ này không có nút Sửa của thông tin chung', () => {
      expect(screen.text('.mep-row-list')).toContain('1 tên-thung = 24 tên-cai');
      expect(screen.buttons()).not.toContain('Sửa');
    });

    it('đổi hệ số: ngừng dòng cũ rồi thêm dòng mới', async () => {
      await stopOld();
      const post = screen.request('POST', CONVERSIONS);
      expect(post.request.body).toEqual({ uomId: 'thung', factor: '12.5' });
      await screen.reply(post, conversion({ id: 'q2', factor: '12.500000' }), 0, 201);
      expect(screen.notifier.infos).toContain('Đã lưu đơn vị quy đổi');
      expect(screen.buttons()).toContain('Thêm đơn vị quy đổi');
    });

    it('thêm dòng mới hỏng thì nói dòng cũ đã ngừng, và lưu lại chỉ còn bước thêm', async () => {
      await stopOld();
      const first = screen.request('POST', CONVERSIONS);
      await screen.problem(first, 422, 'MEP-MD-CONVERSION-INVALID');
      expect(screen.text()).toContain('Dòng cũ đã ngừng dùng nhưng hệ số mới chưa lưu được');
      expect(screen.field('Hệ số').getAttribute('aria-invalid')).toBe('true');
      await screen.type(screen.field('Hệ số'), '12');
      await screen.click('Lưu');
      const second = screen.request('POST', CONVERSIONS);
      expect(second.request.body).toEqual({ uomId: 'thung', factor: '12' });
      expect(second.request.context.get(IDEMPOTENCY_KEY)).not.toBe(first.request.context.get(IDEMPOTENCY_KEY));
    });

    it('hệ số chưa đổi thì không gửi gì', async () => {
      await screen.click('Đổi hệ số');
      await screen.type(screen.field('Hệ số'), '24,0');
      await screen.click('Lưu');
      expect(screen.pending(`${CONVERSIONS}/q1`)).toHaveLength(0);
      expect(screen.text()).toContain('Hệ số chưa đổi.');
    });
  });

  describe('mã vạch', () => {
    beforeEach(async () => {
      start(...ITEM);
      await openTab('barcodes');
      await screen.reply(screen.request('GET', BARCODES), pageOf([barcode()]));
      await screen.reply(screen.request('GET', '/api/items/h1'), item());
      await screen.reply(screen.request('GET', CONVERSIONS), pageOf([conversion()]));
      await screen.nameLabels();
    });

    it('quét rồi Enter là thêm; xong thì ô mã trống, đơn vị giữ nguyên để quét tiếp', async () => {
      await select(screen, 'Đơn vị tính', 'thung');
      await screen.type(screen.field('Mã vạch'), '8930002');
      screen.field('Mã vạch').closest('form')?.requestSubmit();
      await screen.settle();
      const post = screen.request('POST', BARCODES);
      expect(post.request.body).toEqual({ code: '8930002', uomId: 'thung' });
      await screen.reply(post, barcode({ id: 'b2' }), 0, 201);
      expect(screen.field('Mã vạch').value).toBe('');
      expect(screen.field('Đơn vị tính').value).toBe('thung');
    });

    it('mã của mặt hàng khác thì lỗi ở ô mã; mã dạng tem hệ thống bị chặn ngay', async () => {
      await screen.type(screen.field('Mã vạch'), 'I|GHE-01');
      await screen.click('Thêm');
      expect(screen.field('Mã vạch').getAttribute('aria-invalid')).toBe('true');
      await screen.type(screen.field('Mã vạch'), '8930003');
      await screen.click('Thêm');
      await screen.problem(screen.request('POST', BARCODES), 409, 'MEP-MD-BARCODE-TAKEN');
      expect(screen.field('Mã vạch').getAttribute('aria-invalid')).toBe('true');
    });

    it('ngừng dùng một mã', async () => {
      const row = screen.root().querySelector<HTMLElement>('.mep-row-list button');
      row?.click();
      await screen.settle();
      await screen.reply(screen.request('GET', `${BARCODES}/b1`), barcode(), 2);
      const put = screen.request('PUT', `${BARCODES}/b1`);
      expect(put.request.body).toEqual({ status: 'INACTIVE' });
      expect(put.request.headers.get('If-Match')).toBe('"2"');
    });
  });
});
