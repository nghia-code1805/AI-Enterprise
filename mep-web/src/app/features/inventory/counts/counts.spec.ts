import type { ScanMatch, StockCountLineView, StockCountUpdateRequest, StockCountView } from '@api/generated';
import { approval } from '@core/testing/documents';
import { pageOf, pick, select } from '@core/testing/forms';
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
import { changedSince, differenceOf, isDifferent, itemsOutOfStock, problemsBySpot } from './count-lines';

const ID = '01900000-0000-7000-8000-000000000001';
const URL = `/api/stock-counts/${ID}`;
const KEEPER = [
  'inventory.stock-count:read',
  'inventory.stock-count:create',
  'inventory.stock-balance:read',
  'masterdata.location:read',
];
const LIST = 'Hàng cần đếm';
const EXTRA = 'Hàng tìm thấy ngoài danh sách';
const SEEN = 'Hàng đã đếm';

const line = (lineNo: number, extra: Partial<StockCountLineView> = {}): StockCountLineView => ({
  id: `d${String(lineNo)}`,
  lineNo,
  itemId: `h${String(lineNo)}`,
  baseUomId: 'kg',
  locationId: 'o1',
  lotId: null,
  lotNo: null,
  systemQuantity: '100',
  countedQuantity: null,
  unitCost: null,
  amount: null,
  note: null,
  ...extra,
});
const lines = (count: number): StockCountLineView[] => Array.from({ length: count }, (_, row) => line(row + 1));

const count = (extra: Partial<StockCountView> = {}): StockCountView => ({
  id: ID,
  docNo: null,
  docDate: '2026-12-30',
  orgUnitId: 'cn1',
  warehouseId: 'kho1',
  status: 'DRAFT',
  note: null,
  shortageTotal: null,
  surplusTotal: null,
  lines: lines(2),
  version: 1,
  ...extra,
});

describe('phép tính của biên bản kiểm kê', () => {
  it('chênh lệch là số đếm trừ số hệ thống; chưa đếm thì chưa có', () => {
    expect(differenceOf({ systemQuantity: '100', countedQuantity: '97.5' })).toBe('-2.5');
    expect(differenceOf({ systemQuantity: '100', countedQuantity: null })).toBeNull();
    expect(isDifferent({ systemQuantity: '100', countedQuantity: '100.0000' })).toBe(false);
    expect(isDifferent({ systemQuantity: '100', countedQuantity: null })).toBe(false);
    expect(isDifferent({ systemQuantity: '100', countedQuantity: '0' })).toBe(true);
  });

  it('mặt hàng hết tồn: cộng mọi chỗ trong biên bản', () => {
    const found = itemsOutOfStock([
      line(1, { itemId: 'a', systemQuantity: '0' }),
      line(2, { itemId: 'b', systemQuantity: '0' }),
      line(3, { itemId: 'b', systemQuantity: '5' }),
    ]);
    expect([...found]).toEqual(['a']);
  });

  it('tồn đổi: so theo chỗ để vì id dòng đổi sau mỗi lần lưu; dòng chưa đếm thì không lộ số', () => {
    const after = [
      line(1, { id: 'moi1', countedQuantity: '90', systemQuantity: '80' }),
      line(2, { id: 'moi2', systemQuantity: '70' }),
      line(3, { id: 'moi3', countedQuantity: '1', systemQuantity: '100.0000' }),
    ];
    const changed = changedSince(lines(3), after);
    expect([...changed.keys()]).toEqual(['h1|o1|']);
    expect([...changed.values()][0]).toContain('từ 100 thành 80');
  });

  it('lỗi theo dòng của lõi về đúng chỗ để; lỗi không thuộc dòng nào thì bỏ', () => {
    const found = problemsBySpot(lines(2), [
      { field: 'lines[1].systemQuantity', message: 'Tồn đã đổi' },
      { field: 'lines[9].systemQuantity', message: 'x' },
      { field: 'warehouseId', message: 'y' },
    ]);
    expect([...found]).toEqual([['h2|o1|', 'Tồn đã đổi']]);
  });
});

describe('màn hình kiểm kê', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  async function desk(view: StockCountView, state = approval()): Promise<void> {
    await screen.reply(screen.request('GET', `/api/documents/STOCK_COUNT/${ID}/approval`), {
      ...state,
      status: view.status,
    });
    await screen.reply(screen.request('GET', `${URL}/history`), []);
    await screen.nameLabels();
  }
  async function openPage(view: StockCountView, permissions = KEEPER, state = approval()): Promise<void> {
    screen = inventoryScreen(permissions);
    await screen.open(`/inventory/counts/${ID}`);
    await screen.reply(screen.request('GET', URL), view, 3);
    await desk(view, state);
  }

  describe('lập biên bản', () => {
    async function openNew(): Promise<void> {
      screen = inventoryScreen(KEEPER);
      await screen.open('/inventory/counts/new');
      await pick(screen, 'Kho', '/api/warehouses', [{ id: 'kho1', code: 'K1', name: 'Kho chính' }]);
      await screen.nameLabels();
    }

    it('cả kho: gửi itemIds trống rồi sang trang của biên bản', async () => {
      await openNew();
      await screen.click('Lập biên bản');
      const post = screen.request('POST', '/api/stock-counts');
      expect(post.request.body).toMatchObject({ warehouseId: 'kho1', itemIds: null, note: 'Kiểm kê tên-kho1' });
      await screen.reply(post, count(), 1, 201);
      expect(screen.notifier.infos).toContain('Đã lập biên bản');
      expect(screen.pending(URL)).toHaveLength(1);
    });

    it('một số mặt hàng: chưa chọn thì chưa gửi; lỗi phạm vi của lõi hiện dưới bảng', async () => {
      await openNew();
      await select(screen, 'Đếm', 'ITEMS');
      await screen.click('Lập biên bản');
      expect(screen.text('.mep-form-error')).toBe('Chọn ít nhất một mặt hàng.');
      await pickItem(screen, cell(screen, 'Mặt hàng cần đếm', 0, 'itemId'), 'thep', null);
      await screen.click('Lập biên bản');
      const post = screen.request('POST', '/api/stock-counts');
      expect(post.request.body).toMatchObject({ itemIds: ['thep'] });
      await screen.problem(post, 422, 'MEP-INV-STOCK-COUNT-INVALID', [{ field: 'itemIds', message: 'Kho không có' }]);
      expect(screen.text('.mep-form-error')).toBe('Kho không có');
    });
  });

  describe('nhập số đếm', () => {
    it('che số hệ thống cho tới khi dòng đó có số đếm; bấm hiện tất cả thì thấy hết (TK-269)', async () => {
      await openPage(count());
      expect(screen.text('[data-testid="count-uncounted"]')).toContain('Còn 2/2 chỗ chưa đếm');
      expect(cellText(screen, SEEN, 0, 'systemQuantity')).toBe('•••');
      await screen.click('Nhập số đếm');
      expect(cellText(screen, LIST, 0, 'systemQuantity')).toBe('•••');
      await screen.type(cell(screen, LIST, 0, 'countedQuantity'), '97');
      expect(cellText(screen, LIST, 0, 'systemQuantity')).toBe('100');
      expect(cellText(screen, LIST, 0, 'difference')).toBe('Thiếu 3');
      expect(cellText(screen, LIST, 1, 'systemQuantity')).toBe('•••');
      expect(screen.text('[data-testid="count-progress"]')).toBe('Đã đếm 1/2 chỗ.');
      screen.root().querySelector<HTMLInputElement>('.mep-count-tools input')?.click();
      await screen.settle();
      expect(cellText(screen, LIST, 1, 'systemQuantity')).toBe('100');
    });

    it('120 dòng chia hai trang nhưng lưu một lần, đúng thứ tự, kèm hàng tìm thấy', async () => {
      await openPage(count({ lines: lines(120) }));
      await screen.click('Nhập số đếm');
      await screen.type(cell(screen, LIST, 0, 'countedQuantity'), '1');
      await screen.click('Trang sau');
      expect(screen.text('mep-line-pager')).toContain('Trang 2/2, dòng 101–120 trong 120');
      expect(screen.text('mep-line-grid td.mep-lines-no')).toBe('101');
      await screen.type(cell(screen, LIST, 0, 'countedQuantity'), '2');
      await screen.click('+ Thêm dòng');
      await pickItem(screen, cell(screen, EXTRA, 0, 'itemId'), 'son', 'hop');
      await screen.type(cell(screen, EXTRA, 0, 'countedQuantity'), '3');
      await screen.type(cell(screen, EXTRA, 0, 'unitCost'), '50000');
      await screen.click('Lưu số đếm');
      const put = screen.request('PUT', URL);
      expect(put.request.headers.get('If-Match')).toBe('"3"');
      const body = put.request.body as StockCountUpdateRequest;
      expect(body.lines).toHaveLength(121);
      expect(body.lines.map(({ itemId }) => itemId).slice(0, 120)).toEqual(lines(120).map(({ itemId }) => itemId));
      expect(body.lines[0]).toEqual({
        itemId: 'h1',
        locationId: 'o1',
        lotNo: null,
        countedQuantity: '1',
        unitCost: null,
        note: null,
      });
      expect(body.lines[100]?.countedQuantity).toBe('2');
      expect(body.lines[120]).toMatchObject({ itemId: 'son', countedQuantity: '3', unitCost: '50000' });

      await screen.problem(put, 422, 'MEP-INV-STOCK-COUNT-INVALID', [
        { field: 'lines[5].countedQuantity', message: 'Serial chỉ đếm 0 hoặc 1' },
        { field: 'lines[7].unitCost', message: 'Thiếu đơn giá' },
        { field: 'lines[120].lotNo', message: 'Thiếu số lô' },
      ]);
      // Đang ở trang 2 mà lỗi ở trang 1: tự sang trang đó, lỗi vẫn còn sau khi trang được vẽ.
      expect(screen.text('mep-line-pager')).toContain('Trang 1/2');
      expect(cellText(screen, LIST, 5, 'countedQuantity')).toContain('Serial chỉ đếm 0 hoặc 1');
      expect(cellText(screen, EXTRA, 0, 'lotNo')).toContain('Thiếu số lô');
      // Dòng này không có ô đơn giá: lỗi hiện ở cả dòng.
      expect(screen.text(`mep-line-grid[label="${LIST}"]`)).toContain('Thiếu đơn giá');
      await screen.click('Lưu số đếm');
      expect(screen.pending(URL)).toHaveLength(0);
    });

    it('lỗi ở hai trang: hiện trang đầu, lỗi trang sau để lần lưu kế tiếp chứ không chặn ngầm', async () => {
      await openPage(count({ lines: lines(120) }));
      await screen.click('Nhập số đếm');
      await screen.click('Lưu số đếm');
      await screen.problem(screen.request('PUT', URL), 422, 'MEP-INV-STOCK-COUNT-INVALID', [
        { field: 'lines[0].countedQuantity', message: 'Sai một' },
        { field: 'lines[110].countedQuantity', message: 'Sai hai' },
      ]);
      expect(cellText(screen, LIST, 0, 'countedQuantity')).toContain('Sai một');
      await screen.type(cell(screen, LIST, 0, 'countedQuantity'), '1');
      await screen.click('Lưu số đếm');
      await screen.problem(screen.request('PUT', URL), 422, 'MEP-INV-STOCK-COUNT-INVALID', [
        { field: 'lines[110].countedQuantity', message: 'Sai hai' },
      ]);
      expect(screen.text('mep-line-pager')).toContain('Trang 2/2');
      expect(cellText(screen, LIST, 10, 'countedQuantity')).toContain('Sai hai');
    });

    it('ô gõ sai thì chưa sang trang được', async () => {
      await openPage(count({ lines: lines(120) }));
      await screen.click('Nhập số đếm');
      await screen.type(cell(screen, LIST, 0, 'countedQuantity'), 'abc');
      await screen.click('Trang sau');
      expect(screen.text('mep-line-pager')).toContain('Trang 1/2');
    });

    it('kho hết mặt hàng mà đếm thấy thì hỏi đơn giá, dòng khác thì không', async () => {
      await openPage(count({ lines: [line(1, { systemQuantity: '0' }), line(2)] }));
      await screen.click('Nhập số đếm');
      await screen.type(cell(screen, LIST, 0, 'countedQuantity'), '4');
      await screen.type(cell(screen, LIST, 1, 'countedQuantity'), '120');
      expect(cellText(screen, LIST, 0, 'unitCost')).toContain('phải có đơn giá');
      expect(cellText(screen, LIST, 1, 'unitCost')).toBe('—');
    });

    describe('quét mã', () => {
      const item = (id: string, extra: Partial<ScanMatch> = {}) => scanMatch({ itemId: id, itemCode: id, ...extra });

      it('cộng vào đúng dòng, ở trang nào cũng được; hàng ngoài danh sách thì ghi ở bảng thứ hai kèm ô đang đếm', async () => {
        await openPage(count({ lines: lines(120) }));
        await screen.click('Nhập số đếm');
        await scan(screen, [item('h1')], { baseUomId: 'kg' });
        await scan(screen, [item('h1')]);
        expect(cell(screen, LIST, 0, 'countedQuantity').value).toBe('2');
        expect(scanAnswer(screen)).toContain('đã đếm 2.');
        await scan(screen, [item('h120', { uomId: 'bao' })], { baseUomId: 'kg', factors: { bao: '25' } });
        expect(cell(screen, LIST, 19, 'countedQuantity').value).toBe('25');
        await screen.nameLabels();

        await scan(screen, [scanBin('o1', 'A-01')]);
        await scan(screen, [item('la', { kind: 'LOT', lotNo: 'L9' })], { baseUomId: 'kg' });
        for (const target of [...screen.pending('/api/items/la'), ...screen.pending('/api/items/la/uom-conversions')]) {
          await screen.reply(target, { id: 'la', baseUomId: 'kg', ...pageOf([]) });
        }
        await scan(screen, [item('la', { kind: 'LOT', lotNo: 'L9' })]);
        expect(scanAnswer(screen)).toContain('Hàng tìm thấy ngoài danh sách');
        expect(cell(screen, EXTRA, 0, 'countedQuantity').value).toBe('2');
        await screen.click('Lưu số đếm');
        const { lines: sent } = screen.request('PUT', URL).request.body as StockCountUpdateRequest;
        expect(sent).toHaveLength(121);
        expect(sent[120]).toMatchObject({ itemId: 'la', lotNo: 'L9', locationId: 'o1', countedQuantity: '2' });
      });

      it('hàng nằm ở nhiều ô, nhiều lô thì không đoán: đòi quét tem ô, rồi tem lô; ô của kho khác thì từ chối', async () => {
        const at = (lineNo: number, locationId: string | null, lotNo: string | null) =>
          line(lineNo, { itemId: 'son', locationId, lotNo });
        await openPage(count({ lines: [at(1, 'o1', 'L1'), at(2, 'o1', 'L2'), at(3, 'o2', 'L1')] }));
        await screen.click('Nhập số đếm');
        await scan(screen, [item('son')], { baseUomId: 'kg' });
        expect(scanAnswer(screen)).toContain('nằm ở 2 chỗ. Quét tem ô trước');
        await scan(screen, [scanBin('o9', 'C-01', 'kho2')]);
        expect(scanAnswer(screen)).toContain('thuộc kho KHO2');
        await scan(screen, [scanBin('o1', 'A-01')]);
        await scan(screen, [item('son')]);
        expect(scanAnswer(screen)).toContain('có 2 lô ở đây');
        await scan(screen, [item('son', { kind: 'LOT', lotNo: 'L2' })]);
        expect(cell(screen, LIST, 1, 'countedQuantity').value).toBe('1');
        expect(cell(screen, LIST, 0, 'countedQuantity').value).toBe('');
      });

      it('trang đang mở còn ô sai thì không nhảy trang', async () => {
        await openPage(count({ lines: lines(120) }));
        await screen.click('Nhập số đếm');
        await screen.type(cell(screen, LIST, 0, 'countedQuantity'), 'abc');
        await scan(screen, [item('h120')], { baseUomId: 'kg' });
        expect(scanAnswer(screen)).toContain('Sửa ô đang sai');
        expect(cell(screen, LIST, 0, 'countedQuantity').value).toBe('abc');
      });
    });

    it('lưu lại không mất đơn giá đã nhập cho hàng thừa', async () => {
      const found = line(1, { systemQuantity: '0', countedQuantity: '4', unitCost: '50000' });
      await openPage(count({ lines: [found] }));
      await screen.click('Nhập số đếm');
      await screen.type(screen.field('Ghi chú'), 'Đếm lần hai');
      await screen.click('Lưu số đếm');
      const { body } = screen.request('PUT', URL).request;
      expect(body).toMatchObject({ note: 'Đếm lần hai', lines: [{ countedQuantity: '4', unitCost: '50000' }] });
    });

    it('tồn đổi trong lúc đếm: lưu xong thì tô dòng và nói số cũ, số mới', async () => {
      await openPage(count());
      await screen.click('Nhập số đếm');
      await screen.type(cell(screen, LIST, 0, 'countedQuantity'), '97');
      await screen.type(cell(screen, LIST, 1, 'countedQuantity'), '100');
      await screen.click('Lưu số đếm');
      const put = screen.request('PUT', URL);
      await screen.reply(
        put,
        count({
          lines: [line(1, { countedQuantity: '97', systemQuantity: '90' }), line(2, { countedQuantity: '100' })],
        }),
        4,
      );
      expect(screen.notifier.infos).toContain('Đã lưu số đếm');
      expect(screen.text('[data-testid="count-review"]')).toContain('Có 1 dòng cần xem lại');
      expect(screen.text(`mep-line-grid[label="${SEEN}"]`)).toContain('vừa đổi từ 100 thành 90');
    });
  });

  describe('duyệt', () => {
    const done = (extra: Partial<StockCountView> = {}): StockCountView =>
      count({ lines: [line(1, { countedQuantity: '97' }), line(2, { countedQuantity: '100' })], ...extra });

    it('chưa đếm đủ thì không có nút gửi duyệt; đủ rồi thì có', async () => {
      await openPage(count());
      expect(screen.buttons()).not.toContain('Gửi duyệt');
      screen.dispose();
      await openPage(done());
      expect(screen.buttons()).toContain('Gửi duyệt');
      expect(screen.text('dl')).toContain('1/2 chỗ lệch');
    });

    it('tồn đã đổi: lõi từ chối gửi duyệt, tô đúng dòng, bấm lấy lại số hệ thống thì so trước sau', async () => {
      await openPage(done());
      await screen.click('Gửi duyệt');
      await screen.problem(screen.request('POST', `${URL}/submit`), 409, 'MEP-INV-STOCK-COUNT-STALE', [
        { field: 'lines[1].systemQuantity', message: 'Tồn nay là 80' },
      ]);
      expect(screen.text('[data-testid="count-stale"]')).toContain('Lấy lại số hệ thống');
      expect(screen.text(`mep-line-grid[label="${SEEN}"]`)).toContain('Tồn nay là 80');
      await screen.click('Lấy lại số hệ thống');
      const post = screen.request('POST', `${URL}/recalculate`);
      expect(post.request.headers.get('If-Match')).toBe('"3"');
      const fresh = done({
        lines: [line(1, { countedQuantity: '97' }), line(2, { countedQuantity: '100', systemQuantity: '80' })],
      });
      await screen.reply(post, fresh, 4);
      expect(screen.root().querySelector('[data-testid="count-stale"]')).toBeNull();
      expect(screen.text('[data-testid="count-review"]')).toContain('Có 1 dòng cần xem lại');
      expect(screen.text(`mep-line-grid[label="${SEEN}"]`)).toContain('vừa đổi từ 100 thành 80');
    });

    it('người duyệt gặp tồn đã đổi thì được nhắc trả về, không có nút lấy lại', async () => {
      const permissions = ['inventory.stock-count:read', 'inventory.stock-count:approve'];
      await openPage(
        done({ status: 'PENDING_APPROVAL' }),
        permissions,
        approval({ canApprove: true, canReturn: true }),
      );
      expect(cellText(screen, SEEN, 0, 'systemQuantity')).toBe('100');
      await screen.click('Duyệt');
      const [question] = screen.notifier.questions;
      expect(question?.message).toContain('1/2 chỗ lệch');
      expect(question?.message).toContain('không đảo được');
      await screen.problem(screen.request('POST', `${URL}/approve`), 409, 'MEP-INV-STOCK-COUNT-STALE', []);
      expect(screen.text('[data-testid="count-stale"]')).toContain('Trả biên bản về');
      expect(screen.buttons()).not.toContain('Lấy lại số hệ thống');
    });

    it('lọc dòng lệch giữ đúng số thứ tự; biên bản đã ghi sổ có giá trị và không có nút đảo', async () => {
      await openPage(
        done({
          status: 'POSTED',
          docNo: 'KK-2026-000001',
          shortageTotal: '30000',
          lines: [line(1, { countedQuantity: '100' }), line(2, { countedQuantity: '97', amount: '30000' })],
        }),
      );
      await choose(screen, screen.root().querySelector<HTMLInputElement>('[aria-label="Dòng cần xem"]')!, 'DIFFERENT');
      expect(screen.text(`mep-line-grid[label="${SEEN}"] td.mep-lines-no`)).toBe('2');
      expect(cellText(screen, SEEN, 0, 'difference')).toBe('Thiếu 3');
      expect(screen.text()).toContain('30.000');
      expect(screen.buttons()).not.toContain('Lập phiếu đảo');
    });
  });

  it('danh sách lọc theo kho trên địa chỉ, mở được từng biên bản', async () => {
    screen = inventoryScreen(KEEPER);
    await screen.open(`/inventory/counts?warehouseId=${ID}`);
    const list = screen.request('GET', '/api/stock-counts');
    expect(list.request.params.get('warehouseId')).toBe(ID);
    await screen.reply(list, pageOf([{ ...count({ docNo: 'KK-2026-000009' }) }]));
    expect(screen.root().querySelector(`a[href="/inventory/counts/${ID}"]`)?.textContent).toContain('KK-2026-000009');
  });
});
