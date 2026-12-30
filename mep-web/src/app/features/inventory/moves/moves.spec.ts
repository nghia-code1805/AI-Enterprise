import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import type {
  DocumentApproval,
  PickLineView,
  StockMoveDetailView,
  StockMoveLineView,
  StockMoveSourceDraftView,
  StockMoveSourceLineView,
  StockMoveSummaryView,
} from '@api/generated';
import { MfaGate } from '@core/session';
import { itemByCode, pageOf, pasteRows, pick } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { recentRange } from '@shared/dates';
import { provideMepUi } from '@ui';
import { INVENTORY_ROUTES } from '../inventory.routes';
import { scan, scanAnswer, scanBin, scanMatch, typeScan } from '../common/inventory-screen';
import { parseSerials } from './serial-entry';

const KEEPER = [
  'inventory.stock-move:read',
  'inventory.stock-move:create',
  'inventory.stock-move:update',
  'inventory.stock-balance:read',
  'masterdata.location:read',
];
const NEW_RECEIPT = '/inventory/moves/new?sourceDocType=PURCHASE_ORDER&sourceDocId=dm1&moveType=PURCHASE';
const NEW_ISSUE = '/inventory/moves/new?sourceDocType=SALES_ORDER&sourceDocId=db1&moveType=SALES';
const DRAFT = '/api/stock-moves/source-draft';
const SOURCE = '/api/stock-moves/from-source';
const PICKS = '/api/pick-suggestions';
const MOVE = '/api/stock-moves/p1';

const sourceLine = (extra: Partial<StockMoveSourceLineView> = {}): StockMoveSourceLineView => ({
  sourceLineId: 's1',
  itemId: 'thep',
  tracking: 'NONE',
  hasExpiry: false,
  uomId: 'cuon',
  quantity: '10',
  baseUomId: 'kg',
  baseQuantity: '1000',
  lotNo: null,
  locationId: null,
  ...extra,
});

const draft = (extra: Partial<StockMoveSourceDraftView> = {}): StockMoveSourceDraftView => ({
  sourceDocType: 'PURCHASE_ORDER',
  sourceDocId: 'dm1',
  sourceDocNo: 'DMH-2026-000012',
  moveType: 'PURCHASE',
  direction: 'RECEIPT',
  warehouseId: 'kho1',
  partnerType: 'SUPPLIER',
  partnerId: 'ncc1',
  lines: [sourceLine()],
  unfinished: [],
  ...extra,
});
const issueDraft = (extra: Partial<StockMoveSourceDraftView> = {}): StockMoveSourceDraftView =>
  draft({
    sourceDocType: 'SALES_ORDER',
    sourceDocId: 'db1',
    moveType: 'SALES',
    direction: 'ISSUE',
    partnerType: 'CUSTOMER',
    partnerId: 'kh1',
    lines: [
      sourceLine({
        itemId: 'son',
        tracking: 'LOT',
        uomId: 'thung',
        quantity: '2',
        baseUomId: 'hop',
        baseQuantity: '48',
      }),
    ],
    ...extra,
  });

const spot = (lotNo: string | null, quantity: string, extra: Partial<PickLineView> = {}): PickLineView => ({
  sourceLineId: null,
  itemId: 'son',
  lotId: lotNo,
  lotNo,
  expiryDate: null,
  locationId: 'o1',
  locationCode: 'A-01',
  uomId: 'hop',
  quantity,
  ...extra,
});

const line = (extra: Partial<StockMoveLineView> = {}): StockMoveLineView => ({
  id: 'l1',
  lineNo: 1,
  sourceLineId: 's1',
  originalLineId: null,
  itemId: 'ghe',
  uomId: 'cai',
  quantity: '1000',
  baseQuantity: '1000',
  rejectedQuantity: null,
  inspectionNote: null,
  locationId: null,
  toLocationId: null,
  lotId: null,
  lotNo: null,
  manufacturedOn: null,
  expiryDate: null,
  lotIssue: null,
  skippedLotId: null,
  overhead: null,
  unitCost: '5000',
  amount: '5000000',
  ...extra,
});

const move = (extra: Partial<StockMoveDetailView> = {}): StockMoveDetailView => ({
  id: 'p1',
  documentType: 'STOCK_RECEIPT',
  docNo: null,
  docDate: '2026-12-29',
  direction: 'RECEIPT',
  moveType: 'PURCHASE',
  status: 'DRAFT',
  orgUnitId: 'cn1',
  warehouseId: 'kho1',
  toWarehouseId: null,
  partnerType: 'SUPPLIER',
  partnerId: 'ncc1',
  sourceDocType: 'PURCHASE_ORDER',
  sourceDocId: 'dm1',
  sourceException: false,
  reversalOfId: null,
  reversedById: null,
  note: 'Nhập mua theo DMH-2026-000012',
  lines: [line()],
  ...extra,
});

const approval = (extra: Partial<DocumentApproval> = {}): DocumentApproval => ({
  status: 'PENDING_APPROVAL',
  createdBy: 'lan',
  submittedBy: 'lan',
  submittedAt: '2026-12-29T01:00:00Z',
  currentLevel: 1,
  totalLevels: 1,
  levelRoleName: null,
  canApprove: true,
  canReturn: true,
  blockedReason: null,
  exceptionAllowed: false,
  mfaRequired: false,
  ...extra,
});

describe('parseSerials', () => {
  it('nhận danh sách dán từ Excel, từ máy quét, có dòng trống', () => {
    expect(parseSerials('A1\r\nA2\n\n A3\tA4, A5;A6\n')).toEqual(['A1', 'A2', 'A3', 'A4', 'A5', 'A6']);
    expect(parseSerials(' \n')).toEqual([]);
  });
});

describe('màn hình phiếu kho', () => {
  let screen: Screen;
  const mfa = { ensure: vi.fn(() => Promise.resolve(true)), require: vi.fn(() => Promise.resolve(true)) };

  function start(permissions: readonly string[] = KEEPER): void {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    vi.clearAllMocks();
    screen = new Screen([{ path: 'inventory', children: INVENTORY_ROUTES }], permissions, [
      provideMepUi(),
      { provide: MfaGate, useValue: mfa },
    ]);
  }

  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  const cell = (row: number, field: string) =>
    screen
      .root()
      .querySelector<HTMLInputElement>(`td[data-row="${String(row)}"][data-field="${field}"] :is(input, select)`)!;
  const cellText = (row: number, field: string) => screen.text(`td[data-row="${String(row)}"][data-field="${field}"]`);
  const rows = () => screen.root().querySelectorAll('mep-line-grid tbody td.mep-lines-no').length;
  const press = async (label: string) => {
    screen.root().querySelector<HTMLElement>(`[aria-label="${label}"]`)?.click();
    await screen.settle();
  };
  const choose = async (target: HTMLInputElement, value: string) => {
    target.value = value;
    target.dispatchEvent(new Event('change', { bubbles: true }));
    await screen.settle();
  };
  const url = () => TestBed.inject(Router).url;

  describe('danh sách', () => {
    const summary = (extra: Partial<StockMoveSummaryView>): StockMoveSummaryView => ({
      id: 'p1',
      docNo: null,
      docDate: '2026-12-29',
      direction: 'RECEIPT',
      moveType: 'PURCHASE',
      status: 'DRAFT',
      orgUnitId: 'cn1',
      warehouseId: 'kho1',
      toWarehouseId: null,
      partnerType: 'SUPPLIER',
      partnerId: 'ncc1',
      sourceDocType: 'PURCHASE_ORDER',
      sourceDocId: 'dm1',
      reversalOfId: null,
      summary: 'Nhập mua theo DMH-2026-000012',
      createdBy: 'lan',
      ...extra,
    });

    it('đối tác tra đúng loại của từng dòng; phiếu không có đối tác thì để trống', async () => {
      start();
      await screen.open('/inventory/moves');
      const list = screen.request('GET', '/api/stock-moves');
      expect(list.request.params.get('from')).toBe(recentRange().from);
      expect(list.request.params.get('sort')).toBe('docDate,desc');
      await screen.reply(
        list,
        pageOf([
          summary({}),
          summary({ id: 'p2', moveType: 'SALES', direction: 'ISSUE', partnerType: 'CUSTOMER', partnerId: 'kh1' }),
          summary({ id: 'p3', moveType: 'TRANSFER', direction: 'TRANSFER', partnerType: null, partnerId: null }),
        ]),
      );
      expect(screen.request('GET', '/api/labels/SUPPLIER').request.params.getAll('ids')).toEqual(['ncc1']);
      expect(screen.request('GET', '/api/labels/CUSTOMER').request.params.getAll('ids')).toEqual(['kh1']);
      expect(screen.text('tbody')).toContain('Nhập mua');
      expect(screen.root().querySelector('tbody a')?.getAttribute('href')).toBe('/inventory/moves/p1');
    });

    it('loại phiếu lạ trên địa chỉ bị bỏ; không có quyền lập thì không có nút lập', async () => {
      start(['inventory.stock-move:read']);
      await screen.open('/inventory/moves?moveType=LA');
      expect(screen.request('GET', '/api/stock-moves').request.params.has('moveType')).toBe(false);
      expect(screen.text()).not.toContain('Lập');
      await screen.go('/inventory/moves?moveType=TRANSFER');
      expect(screen.request('GET', '/api/stock-moves').request.params.get('moveType')).toBe('TRANSFER');
    });
  });

  describe('quét mã', () => {
    beforeEach(() => start());
    const steel = { baseUomId: 'kg', factors: { cuon: '100', thanh: '30' } };
    const paint = { baseUomId: 'hop', factors: { thung: '24' } };
    const roll = scanMatch({ uomId: 'cuon', uomName: 'Cuộn' });
    const box = scanMatch({ itemId: 'son', itemCode: 'SON', itemName: 'Sơn', uomId: 'hop', uomName: 'Hộp' });

    async function openReceipt(view = draft()): Promise<void> {
      await screen.open(NEW_RECEIPT);
      await screen.reply(screen.request('GET', DRAFT), view);
      await screen.nameLabels();
    }

    it('phiếu nhập: lần quét đầu bỏ số điền sẵn, mỗi lần cộng một; quét tem ô thì cất vào ô đó; Enter không lưu phiếu', async () => {
      await openReceipt(draft({ lines: [sourceLine(), sourceLine({ sourceLineId: 's2', itemId: 'dinh' })] }));
      const enter = await typeScan(screen, 'THEP');
      expect(enter.defaultPrevented).toBe(true);
      expect(screen.pending(SOURCE)).toHaveLength(0);
      const asked = screen.request('GET', '/api/scan');
      expect(asked.request.params.get('code')).toBe('THEP');
      expect(screen.field('Quét mã').value).toBe('');
      await screen.reply(asked, [roll]);
      await screen.reply(screen.request('GET', '/api/items/thep'), { id: 'thep', baseUomId: 'kg' });
      await screen.reply(
        screen.request('GET', '/api/items/thep/uom-conversions'),
        pageOf([{ uomId: 'cuon', factor: '100', status: 'ACTIVE' }]),
      );
      expect(rows()).toBe(1);
      expect(cell(0, 'quantity').value).toBe('1');
      expect(scanAnswer(screen)).toBe('THEP · Thép cuộn: 1.');
      expect(screen.text('[data-testid="move-missing"]')).toContain('tên-dinh');
      await scan(screen, [roll]);
      expect(cell(0, 'quantity').value).toBe('2');

      await scan(screen, [scanBin('o9', 'B-09')]);
      expect(screen.text('[data-testid="scan-place"]')).toContain('Ô B-09');
      await scan(screen, [roll]);
      expect(rows()).toBe(2);
      await screen.click('Lưu nháp');
      expect(screen.request('POST', SOURCE).request.body).toMatchObject({
        lines: [
          { sourceLineId: 's1', quantity: '2', locationId: null },
          { sourceLineId: 's1', quantity: '1', locationId: 'o9' },
        ],
      });
    });

    it('từ chối: hàng ngoài đơn, ô của kho khác, đã đủ số, đơn vị không cộng chẵn; số trên phiếu không đổi', async () => {
      await openReceipt(draft({ lines: [sourceLine({ quantity: '1', baseQuantity: '100' })] }));
      await scan(screen, [scanMatch({ itemId: 'la', itemCode: 'LA', itemName: 'Hàng lạ' })]);
      expect(scanAnswer(screen)).toContain('LA · Hàng lạ không có trong phần còn lại của đơn.');
      expect(cell(0, 'quantity').value).toBe('1');
      await scan(screen, [scanBin('o1', 'A-01', 'kho2')]);
      expect(scanAnswer(screen)).toContain('Ô A-01 thuộc kho KHO2');
      await scan(screen, [roll], steel);
      await scan(screen, [roll]);
      expect(scanAnswer(screen)).toContain('đã đủ số còn lại của đơn');
      expect(cell(0, 'quantity').value).toBe('1');
    });

    it('đơn tính theo đơn vị không quy ra chẵn thì bảo nhập tay', async () => {
      await openReceipt(draft({ lines: [sourceLine({ uomId: 'bo', quantity: '4', baseQuantity: '28' })] }));
      await scan(screen, [scanMatch()], { baseUomId: 'kg', factors: { bo: '7' } });
      expect(scanAnswer(screen)).toContain('không cộng được một Kg. Nhập số bằng tay.');
    });

    it('không khớp thì báo; chữ có dấu thì nhắc tắt bộ gõ; lỗi mạng thì mã sau vẫn quét được', async () => {
      await openReceipt();
      await typeScan(screen, 'L|SƠN|1');
      await screen.reply(screen.request('GET', '/api/scan'), []);
      expect(scanAnswer(screen)).toContain('tắt bộ gõ tiếng Việt');
      await typeScan(screen, 'KHONG');
      await screen.problem(screen.request('GET', '/api/scan'), 503, 'MEP-API-BUSY');
      expect(scanAnswer(screen)).toContain('Chưa tra được mã KHONG');
      await scan(screen, []);
      expect(scanAnswer(screen)).toBe('Không có gì khớp “MA”.');
    });

    it('khớp nhiều nơi: bỏ trước mặt hàng ngoài đơn; còn nhiều thì hỏi và khóa ô quét tới khi chọn', async () => {
      await openReceipt(
        draft({
          lines: [sourceLine(), sourceLine({ sourceLineId: 's2', itemId: 'son', uomId: 'hop', quantity: '5' })],
        }),
      );
      await scan(screen, [scanMatch({ itemId: 'la' }), roll], undefined);
      for (const target of screen.pending('/api/items/thep')) {
        await screen.reply(target, { id: 'thep', baseUomId: 'kg' });
      }
      await screen.reply(
        screen.request('GET', '/api/items/thep/uom-conversions'),
        pageOf([{ uomId: 'cuon', factor: '100', status: 'ACTIVE' }]),
      );
      expect(cell(0, 'quantity').value).toBe('1');

      await scan(screen, [roll, box]);
      expect(screen.field('Quét mã').disabled).toBe(true);
      await screen.click('Mặt hàng: SON · Sơn');
      await screen.reply(screen.request('GET', '/api/items/son'), { id: 'son', baseUomId: 'hop' });
      await screen.reply(screen.request('GET', '/api/items/son/uom-conversions'), pageOf([]));
      expect(cellText(1, 'itemId')).toBe('tên-son');
      expect(cell(1, 'quantity').value).toBe('1');
      expect(screen.field('Quét mã').disabled).toBe(false);
    });

    it('phiếu xuất: quét thùng thì cộng theo đơn vị cơ sở, lấy ở lô nên lấy trước, hết chỗ đó thì sang chỗ kế', async () => {
      await screen.open(NEW_ISSUE);
      await screen.reply(screen.request('GET', DRAFT), issueDraft());
      const lines = [spot('L1', '24'), spot('L2', '30')];
      await screen.reply(screen.request('GET', PICKS), {
        warehouseId: 'kho1',
        demands: [],
        lines: lines.map((one) => ({ ...one, sourceLineId: 's1' })),
      });
      const carton = { ...box, uomId: 'thung', uomName: 'Thùng' };
      await typeScan(screen, 'SON');
      await screen.reply(screen.request('GET', '/api/scan'), [carton]);
      await screen.reply(screen.request('GET', '/api/items/son'), { id: 'son', baseUomId: 'hop' });
      await screen.reply(
        screen.request('GET', '/api/items/son/uom-conversions'),
        pageOf([{ uomId: 'thung', factor: '24', status: 'ACTIVE' }]),
      );
      for (const target of screen.pending(PICKS)) {
        await screen.reply(target, { warehouseId: 'kho1', demands: [], lines });
      }
      expect(rows()).toBe(1);
      expect(cell(0, 'quantity').value).toBe('24');
      expect(cell(0, 'place').value).toBe('o1|L1');
      await scan(screen, [carton]);
      expect(rows()).toBe(2);
      expect(cell(1, 'place').value).toBe('o1|L2');
      await scan(screen, [{ ...box, kind: 'LOT', lotNo: 'L1' }], paint);
      expect(scanAnswer(screen)).toContain('đã đủ số còn lại của đơn');
    });

    it('chuyển kho: chưa chọn kho thì nhắc; quét ô kho đi và ô kho đến; cùng hàng cùng chỗ thì cộng dồn', async () => {
      await screen.open('/inventory/moves/new?moveType=TRANSFER');
      await scan(screen, [scanMatch()]);
      expect(scanAnswer(screen)).toContain('Chọn kho trước');
      await pick(screen, 'Kho đi', '/api/warehouses', [{ id: 'kho1', code: 'K1', name: 'Kho 1' }]);
      await pick(screen, 'Kho đến', '/api/warehouses', [{ id: 'kho2', code: 'K2', name: 'Kho 2' }]);
      await scan(screen, [scanBin('o7', 'X-07', 'kho2')]);
      expect(screen.text('[data-testid="scan-place"]')).toContain('Ô X-07');
      await typeScan(screen, 'SON');
      await screen.reply(screen.request('GET', '/api/scan'), [box]);
      await screen.reply(screen.request('GET', '/api/items/son'), { id: 'son', baseUomId: 'hop' });
      await screen.reply(screen.request('GET', '/api/items/son/uom-conversions'), pageOf([]));
      await screen.reply(screen.request('GET', PICKS), { warehouseId: 'kho1', demands: [], lines: [spot(null, '3')] });
      for (const target of screen.pending('/api/items/son')) {
        await screen.reply(target, { id: 'son', baseUomId: 'hop' });
      }
      for (const target of screen.pending('/api/items/son/uom-conversions')) {
        await screen.reply(target, pageOf([]));
      }
      await screen.nameLabels();
      await scan(screen, [box]);
      expect(rows()).toBe(1);
      expect(cell(0, 'quantity').value).toBe('2');
      await scan(screen, [box]);
      await scan(screen, [box]);
      expect(scanAnswer(screen)).toContain('đã lấy hết 3 ở kho này');
      await screen.click('Lưu nháp');
      expect(screen.request('POST', '/api/stock-moves').request.body).toMatchObject({
        lines: [{ itemId: 'son', uomId: 'hop', quantity: '3', locationId: 'o1', toLocationId: 'o7' }],
      });
    });

    it('không có quyền xem tồn thì không có ô quét', async () => {
      screen.dispose();
      start(KEEPER.filter((code) => code !== 'inventory.stock-balance:read'));
      await openReceipt();
      expect(screen.root().querySelector('mep-scan-box input')).toBeNull();
    });
  });

  describe('lập phiếu nhập từ đơn mua', () => {
    beforeEach(() => start());

    it('phòng mua không xem được danh mục vị trí: chỉ thấy ô hệ thống điền sẵn, vẫn gửi ô đó', async () => {
      screen.dispose();
      start(KEEPER.filter((code) => code !== 'masterdata.location:read'));
      await openReceipt(draft({ lines: [sourceLine({ locationId: 'o1' })] }));
      expect(cell(0, 'locationId')).toBeNull();
      expect(cellText(0, 'locationId')).toBe('tên-o1');
      await screen.click('Lưu nháp');
      expect(screen.request('POST', SOURCE).request.body).toMatchObject({ lines: [{ locationId: 'o1' }] });
    });

    async function openReceipt(view: StockMoveSourceDraftView): Promise<void> {
      await screen.open(NEW_RECEIPT);
      await screen.reply(screen.request('GET', DRAFT), view);
      await screen.nameLabels();
    }

    it('mở ra có đủ dòng còn lại; ghi số không đạt rồi lưu thì gửi đúng dòng nguồn, không gửi giá hay mặt hàng', async () => {
      await openReceipt(draft());
      expect(screen.text('h1')).toBe('Lập phiếu nhập kho: nhập mua');
      expect(cellText(0, 'itemId')).toBe('tên-thep');
      expect(cellText(0, 'remaining')).toBe('10');
      expect(cell(0, 'quantity').value).toBe('10');
      expect(cell(0, 'lotNo')).toBeNull();
      expect(cell(0, 'expiryDate')).toBeNull();
      expect(screen.buttons()).not.toContain('+ Thêm dòng');
      await screen.type(cell(0, 'quantity'), '8');
      await screen.type(cell(0, 'rejectedQuantity'), '2');
      await screen.type(cell(0, 'inspectionNote'), 'Rỉ sét');
      await screen.click('Lưu nháp');
      const sent = screen.request('POST', SOURCE);
      expect(sent.request.body).toMatchObject({
        sourceDocType: 'PURCHASE_ORDER',
        sourceDocId: 'dm1',
        moveType: 'PURCHASE',
        note: null,
        lines: [
          {
            sourceLineId: 's1',
            itemId: null,
            uomId: null,
            unitCost: null,
            quantity: '8',
            rejectedQuantity: '2',
            inspectionNote: 'Rỉ sét',
          },
        ],
      });
      await screen.reply(sent, move(), 1, 201);
      expect(url()).toBe('/inventory/moves/p1');
    });

    it('cột lô và hạn dùng chỉ có ở mặt hàng cần; thiếu số lô thì chưa gửi', async () => {
      await openReceipt(
        draft({
          lines: [
            sourceLine(),
            sourceLine({ sourceLineId: 's2', itemId: 'son', tracking: 'LOT', hasExpiry: true, locationId: 'o1' }),
          ],
        }),
      );
      expect(cell(0, 'lotNo')).toBeNull();
      expect(cell(0, 'expiryDate')).toBeNull();
      expect(cell(1, 'lotNo')).not.toBeNull();
      await screen.click('Lưu nháp');
      expect(screen.pending(SOURCE)).toHaveLength(0);
      await screen.type(cell(1, 'lotNo'), 'L-07');
      await screen.type(cell(1, 'expiryDate'), '31/12/2027');
      await screen.click('Lưu nháp');
      const [, second] = (screen.request('POST', SOURCE).request.body as { lines: object[] }).lines;
      expect(second).toMatchObject({ lotNo: 'L-07', expiryDate: '2027-12-31', locationId: 'o1' });
    });

    it('tách dòng lấy phần còn thiếu; cộng lại vượt phần còn lại thì chưa gửi', async () => {
      await openReceipt(draft());
      await screen.type(cell(0, 'quantity'), '6');
      await press('Tách dòng 1');
      expect(rows()).toBe(2);
      expect(cell(1, 'quantity').value).toBe('4');
      await screen.type(cell(1, 'quantity'), '5');
      await screen.click('Lưu nháp');
      expect(cellText(1, 'quantity')).toContain('vượt phần còn lại (10)');
      expect(screen.pending(SOURCE)).toHaveLength(0);
      await screen.type(cell(0, 'quantity'), '5');
      await screen.click('Lưu nháp');
      expect(screen.pending(SOURCE)).toHaveLength(1);
    });

    it('xóa một dòng thì phiếu nhắc phần chưa có, thêm lại được', async () => {
      await openReceipt(
        draft({ lines: [sourceLine(), sourceLine({ sourceLineId: 's2', itemId: 'oc', quantity: '3' })] }),
      );
      expect(screen.root().querySelector('[data-testid="move-missing"]')).toBeNull();
      await press('Xóa dòng 2');
      expect(screen.text('[data-testid="move-missing"]')).toContain('tên-oc, còn 3');
      await screen.click('Thêm lại');
      expect(rows()).toBe(2);
      expect(screen.root().querySelector('[data-testid="move-missing"]')).toBeNull();
    });

    it('mặt hàng theo serial: dán nhiều số, mỗi số một dòng; số trùng hoặc quá số còn lại thì không nhận', async () => {
      await openReceipt(
        draft({ lines: [sourceLine({ itemId: 'may', tracking: 'SERIAL', quantity: '3', baseQuantity: '3' })] }),
      );
      expect(rows()).toBe(0);
      const box = screen.root().querySelector('textarea') as unknown as HTMLInputElement;
      await screen.type(box, 'M1\nM2\nM1');
      expect(screen.text('mep-serial-entry')).toContain('Số M1 bị trùng');
      await screen.type(box, 'M1\nM2\nM3\nM4');
      expect(screen.text('mep-serial-entry')).toContain('nhiều hơn số còn chờ nhập');
      await screen.type(box, 'M1\nM2');
      await screen.click('Thêm 2 số serial');
      expect(rows()).toBe(2);
      expect(cell(1, 'lotNo').value).toBe('M2');
      expect(cell(1, 'quantity').value).toBe('1');
      expect(screen.text('mep-serial-entry')).toContain('còn chờ nhập 1');
      await screen.type(screen.root().querySelector('textarea') as unknown as HTMLInputElement, 'M3');
      await screen.click('Thêm 1 số serial');
      expect(screen.root().querySelector('mep-serial-entry')).toBeNull();
    });

    it('đơn đang có phiếu làm dở thì hỏi trước (TK-268)', async () => {
      await openReceipt(draft({ unfinished: [{ id: 'p9', status: 'DRAFT', createdBy: 'minh' }] }));
      expect(screen.text('[data-testid="move-unfinished"]')).toContain('Mở phiếu của tên-minh, nháp');
      expect(rows()).toBe(0);
      await screen.click('Vẫn lập phiếu mới');
      expect(rows()).toBe(1);
    });

    it('chứng từ không còn gì để nhập, hoặc lõi từ chối, thì nói rõ', async () => {
      await openReceipt(draft({ lines: [] }));
      expect(screen.text()).toContain('không còn gì để lập');
      await screen.go('/inventory/moves/new?sourceDocType=PURCHASE_ORDER&sourceDocId=dm2');
      await screen.problem(screen.request('GET', DRAFT), 409, 'MEP-PUR-ORDER-NOT-OPEN');
      expect(screen.text()).toContain('Đơn mua: Chi tiết lỗi');
      await screen.click('Thử lại');
      expect(screen.pending(DRAFT)).toHaveLength(1);
    });
  });

  describe('lập phiếu xuất từ đơn bán', () => {
    const SPOTS = [spot('L1', '30'), spot('L2', '100', { locationId: 'o2', locationCode: 'A-02' })];
    const demand = (extra: object = {}) => ({
      sourceLineId: 's1',
      itemId: 'son',
      uomId: 'hop',
      required: '48',
      shortage: '0',
      expiredQuantity: '0',
      ...extra,
    });

    async function openIssue(lines: PickLineView[], demands = [demand()], spots = SPOTS): Promise<void> {
      await screen.open(NEW_ISSUE);
      await screen.reply(screen.request('GET', DRAFT), issueDraft());
      const bySource = screen.request('GET', PICKS);
      expect(bySource.request.params.get('sourceDocId')).toBe('db1');
      await screen.reply(bySource, { warehouseId: 'kho1', demands, lines });
      if (lines.length > 0) {
        const byItem = screen.request('GET', PICKS);
        expect(byItem.request.params.get('itemId')).toBe('son');
        await screen.reply(byItem, { warehouseId: 'kho1', demands: [], lines: spots });
      }
      await screen.nameLabels();
    }
    const suggested = [
      spot('L1', '30', { sourceLineId: 's1' }),
      spot('L2', '18', { sourceLineId: 's1', locationId: 'o2', locationCode: 'A-02' }),
    ];

    it('điền sẵn lô và ô theo thứ tự nên lấy, tính theo đơn vị cơ sở', async () => {
      start();
      await openIssue(suggested);
      expect(rows()).toBe(2);
      expect(cellText(0, 'remaining')).toBe('48');
      expect(cellText(0, 'uomId')).toBe('tên-hop');
      expect(cell(0, 'place').value).toBe('o1|L1');
      expect(Array.from(cell(0, 'place').querySelectorAll('option')).map((o) => o.textContent.trim())).toEqual([
        'Lô L1 · A-01 · còn 30',
        'Lô L2 · A-02 · còn 100',
      ]);
      expect(screen.root().querySelector('.mep-lines-warning')).toBeNull();
      await screen.click('Lưu nháp');
      expect((screen.request('POST', SOURCE).request.body as { lines: object[] }).lines).toMatchObject([
        { sourceLineId: 's1', uomId: 'hop', quantity: '30', lotNo: 'L1', locationId: 'o1', itemId: null },
        { sourceLineId: 's1', uomId: 'hop', quantity: '18', lotNo: 'L2', locationId: 'o2', itemId: null },
      ]);
    });

    it('chọn lô khác lô nên lấy, hoặc lấy quá số ở chỗ đó: nhắc cạnh ô mà không chặn (TK-267)', async () => {
      start();
      await openIssue([spot('L1', '30', { sourceLineId: 's1' })]);
      await choose(cell(0, 'place'), 'o2|L2');
      expect(cellText(0, 'place')).toContain('Nên lấy lô L1 trước, còn 30');
      await choose(cell(0, 'place'), 'o1|L1');
      expect(cellText(0, 'place')).not.toContain('Nên lấy');
      await screen.type(cell(0, 'quantity'), '40');
      expect(cellText(0, 'quantity')).toContain('Chỗ này chỉ còn 30');
      await screen.click('Lưu nháp');
      expect(screen.pending(SOURCE)).toHaveLength(1);
    });

    it('kho thiếu hàng thì nêu số thiếu; mặt hàng không còn chỗ nào thì nằm ở phần chưa có', async () => {
      start();
      await openIssue([], [demand({ shortage: '48', expiredQuantity: '5' })]);
      expect(screen.text('[data-testid="move-shortages"]')).toContain('cần 48, thiếu 48 (có 5 đã hết hạn dùng)');
      expect(screen.text('[data-testid="move-missing"]')).toContain('còn 48 tên-hop');
      await screen.click('Lưu nháp');
      expect(screen.text()).toContain('Phiếu cần ít nhất một dòng hàng');
    });

    it('lõi báo sai lô thì lỗi về ô gộp; lỗi của ô không hiện thì về cả dòng', async () => {
      start();
      await openIssue(suggested);
      await screen.click('Lưu nháp');
      await screen.problem(screen.request('POST', SOURCE), 422, 'MEP-INV-STOCK-MOVE-INVALID', [
        { field: 'lines[1].lotNo', message: 'Không có lô L2.' },
        { field: 'lines[0].sourceLineId', message: 'Không có dòng này trên chứng từ nguồn.' },
      ]);
      expect(cellText(1, 'place')).toContain('Không có lô L2.');
      expect(screen.text('mep-line-grid')).toContain('Không có dòng này trên chứng từ nguồn.');
    });

    it('không có quyền xem tồn hoặc gợi ý lỗi thì vẫn lập được, tự chọn chỗ', async () => {
      start(['inventory.stock-move:read', 'inventory.stock-move:create']);
      await screen.open(NEW_ISSUE);
      await screen.reply(screen.request('GET', DRAFT), issueDraft());
      expect(screen.pending(PICKS)).toHaveLength(0);
      expect(cell(0, 'quantity').value).toBe('48');
      screen.dispose();

      start();
      await screen.open(NEW_ISSUE);
      await screen.reply(screen.request('GET', DRAFT), issueDraft());
      await screen.problem(screen.request('GET', PICKS), 500, 'MEP-API-INTERNAL');
      expect(screen.text()).toContain('Chưa lấy được gợi ý');
      expect(cell(0, 'quantity').value).toBe('48');
    });
  });

  describe('chuyển kho', () => {
    const named = (id: string) => ({ id, code: id.toUpperCase(), name: `Kho ${id}` });

    async function fromTo(): Promise<void> {
      await screen.open('/inventory/moves/new');
      expect(screen.text('h1')).toBe('Lập phiếu chuyển kho');
      await pick(screen, 'Kho đi', '/api/warehouses', [named('k1')]);
      await pick(screen, 'Kho đến', '/api/warehouses', [named('k2')]);
    }
    async function chooseItem(): Promise<void> {
      const input = cell(0, 'itemId');
      input.focus();
      await screen.type(input, 'so');
      await new Promise((resolve) => setTimeout(resolve, 320));
      await screen.reply(
        screen.request('GET', '/api/items'),
        pageOf([{ id: 'son', code: 'SON', name: 'Sơn', itemType: 'MERCHANDISE' }]),
      );
      const own = input.closest('mep-lookup')?.querySelector<HTMLElement>('[role="option"]');
      (own ?? Array.from(document.querySelectorAll<HTMLElement>('[role="option"]')).at(-1))?.click();
      await screen.settle();
      await screen.reply(screen.request('GET', '/api/items/son'), { id: 'son', baseUomId: 'hop' });
      await screen.reply(screen.request('GET', '/api/items/son/uom-conversions'), pageOf([]));
      await screen.nameLabels();
    }

    it('chọn mặt hàng thì điền đơn vị cơ sở và chỗ nên lấy ở kho đi', async () => {
      start();
      await fromTo();
      await chooseItem();
      const spots = screen.request('GET', PICKS);
      expect(spots.request.params.get('warehouseId')).toBe('k1');
      await screen.reply(spots, { warehouseId: 'k1', demands: [], lines: [spot('L1', '30')] });
      expect(cell(0, 'uomId').value).toBe('hop');
      expect(cell(0, 'place').value).toBe('o1|L1');
      await screen.type(cell(0, 'quantity'), '5');
      await screen.click('Lưu nháp');
      expect(screen.request('POST', '/api/stock-moves').request.body).toMatchObject({
        moveType: 'TRANSFER',
        warehouseId: 'k1',
        toWarehouseId: 'k2',
        lines: [{ itemId: 'son', uomId: 'hop', quantity: '5', lotNo: 'L1', locationId: 'o1', sourceLineId: null }],
      });
    });

    it('đổi kho đi thì chỗ lấy cũ bị bỏ và hỏi lại ở kho mới', async () => {
      start();
      await fromTo();
      await chooseItem();
      await screen.reply(screen.request('GET', PICKS), { warehouseId: 'k1', demands: [], lines: [spot('L1', '30')] });
      await pick(screen, 'Kho đi', '/api/warehouses', [named('k3')]);
      const again = screen.request('GET', PICKS);
      expect(again.request.params.get('warehouseId')).toBe('k3');
      expect(cell(0, 'place').value).toBe('');
      await screen.reply(again, { warehouseId: 'k3', demands: [], lines: [] });
      expect(cell(0, 'place').value).toBe('');
    });
  });

  describe('xuất dùng chung', () => {
    const USER = [...KEEPER, 'accounting.account:read', 'masterdata.org-unit:read'];
    const account = (code: string) => ({ code, name: `Tài khoản ${code}`, detail: false });
    const pickIn = async (input: HTMLInputElement, path: string, reply: object) => {
      input.focus();
      await screen.type(input, 'ab');
      await new Promise((resolve) => setTimeout(resolve, 320));
      await screen.reply(screen.request('GET', path), reply);
      const own = input.closest('mep-lookup')?.querySelector<HTMLElement>('[role="option"]');
      (own ?? Array.from(document.querySelectorAll<HTMLElement>('[role="option"]')).at(-1))?.click();
      await screen.settle();
    };
    async function openForm(code: string): Promise<void> {
      start(USER);
      await screen.open('/inventory/moves/new?moveType=OVERHEAD');
      expect(screen.text('h1')).toBe('Lập phiếu xuất dùng chung');
      await pick(screen, 'Kho xuất', '/api/warehouses', [{ id: 'k1', code: 'K1', name: 'Kho chính' }]);
      await pickIn(
        cell(0, 'itemId'),
        '/api/items',
        pageOf([
          { id: 'ban', code: 'BAN', name: 'Bàn', accountingGroup: 'MERCHANDISE' },
          { id: 'dau', code: 'DAU', name: 'Dầu máy', accountingGroup: 'RAW_MATERIAL' },
        ]),
      );
      await screen.reply(screen.request('GET', '/api/items/dau'), { id: 'dau', baseUomId: 'lit' });
      await screen.reply(screen.request('GET', '/api/items/dau/uom-conversions'), pageOf([]));
      await screen.nameLabels();
      await screen.reply(screen.request('GET', PICKS), {
        warehouseId: 'k1',
        demands: [],
        lines: [spot(null, '30', { itemId: 'dau', uomId: 'lit' })],
      });
      await screen.type(cell(0, 'quantity'), '5');
      await pickIn(cell(0, 'expenseAccountCode'), '/api/postable-accounts', { items: [account(code)], more: false });
      await pickIn(
        cell(0, 'expenseOrgUnitId'),
        '/api/org-units',
        pageOf([{ id: 'xuong', code: 'PX1', name: 'Xưởng 1' }]),
      );
      await screen.nameLabels();
    }

    it('quét thành phẩm thì từ chối như chọn tay', async () => {
      await openForm('6272');
      await typeScan(screen, 'BAN');
      await screen.reply(screen.request('GET', '/api/scan'), [
        scanMatch({ itemId: 'ban', itemCode: 'BAN', itemName: 'Bàn', uomId: 'cai' }),
      ]);
      await screen.reply(screen.request('GET', PICKS), {
        warehouseId: 'k1',
        demands: [],
        lines: [spot(null, '9', { itemId: 'ban', uomId: 'cai' })],
      });
      await screen.reply(screen.request('GET', '/api/items/ban'), {
        id: 'ban',
        baseUomId: 'cai',
        accountingGroup: 'FINISHED_GOODS',
      });
      await screen.reply(screen.request('GET', '/api/items/ban/uom-conversions'), pageOf([]));
      expect(scanAnswer(screen)).toContain('Chỉ xuất dùng chung được nguyên vật liệu');
      expect(rows()).toBe(1);
    });

    it('dán từ Excel: chỉ nhận nguyên vật liệu, công cụ; dòng dán theo tài khoản, bộ phận đang có', async () => {
      await openForm('6272');
      await pasteRows(screen, 'BAN\tCái\t1\nCUA\tCái\t2', [
        itemByCode('BAN'),
        itemByCode('CUA', { accountingGroup: 'TOOLS' }),
      ]);
      expect(screen.text('.mep-paste-preview')).toContain('Chỉ xuất dùng chung được nguyên vật liệu');
      await screen.click('Thêm 1 dòng');
      await screen.reply(screen.request('GET', PICKS), { warehouseId: 'k1', demands: [], lines: [] });
      await screen.click('Lưu nháp');
      expect(screen.request('POST', '/api/stock-moves').request.body).toMatchObject({
        lines: [
          { itemId: 'dau' },
          { itemId: 'cua', uomId: 'cai', quantity: '2', expenseAccountCode: '6272', expenseOrgUnitId: 'xuong' },
        ],
      });
    });

    it('gửi tài khoản, bộ phận của từng dòng; dòng mới theo dòng trên', async () => {
      await openForm('6272');
      expect(screen.text()).not.toContain('Phân bổ nhiều tháng');
      await screen.click('+ Thêm dòng');
      await screen.nameLabels();
      expect(cell(1, 'expenseOrgUnitId').value).toContain('tên-xuong');
      await screen.click('Lưu nháp');
      const { body } = screen.request('POST', '/api/stock-moves').request;
      expect(body).toMatchObject({ moveType: 'OVERHEAD', warehouseId: 'k1', toWarehouseId: null });
      expect((body as { lines: object[] }).lines).toEqual([
        expect.objectContaining({
          itemId: 'dau',
          sourceLineId: null,
          uomId: 'lit',
          quantity: '5',
          locationId: 'o1',
          expenseAccountCode: '6272',
          expenseOrgUnitId: 'xuong',
          allocationMonths: null,
          allocationStart: null,
          allocationExpenseAccountCode: null,
        }),
      ]);
    });

    it('qua 242: thiếu lịch phân bổ thì chưa gửi; có đủ thì gửi số tháng dạng số', async () => {
      await openForm('2421');
      expect(screen.text('fieldset')).toContain('Phân bổ nhiều tháng');
      await screen.click('Lưu nháp');
      expect(screen.pending('/api/stock-moves')).toHaveLength(0);
      await screen.type(screen.field('Số tháng phân bổ'), '1');
      await screen.click('Lưu nháp');
      expect(screen.text('fieldset')).toContain('Từ 2 đến 120 tháng.');
      await screen.type(screen.field('Số tháng phân bổ'), '12');
      const month = Array.from(screen.field('Bắt đầu từ').querySelectorAll('option')).at(-1)?.value ?? '';
      await choose(screen.field('Bắt đầu từ'), month);
      await pickIn(screen.field('Phân bổ vào tài khoản'), '/api/postable-accounts', {
        items: [account('6273')],
        more: false,
      });
      await screen.click('Lưu nháp');
      const { body } = screen.request('POST', '/api/stock-moves').request;
      expect((body as { lines: object[] }).lines[0]).toMatchObject({
        expenseAccountCode: '2421',
        allocationMonths: 12,
        allocationStart: month,
        allocationExpenseAccountCode: '6273',
      });
    });

    it('nút lập chỉ có khi tra được tài khoản kế toán', async () => {
      start(USER);
      await screen.open('/inventory/moves');
      const link = () => screen.root().querySelector('a[href="/inventory/moves/new?moveType=OVERHEAD"]');
      expect(link()).not.toBeNull();
      screen.dispose();
      start();
      await screen.open('/inventory/moves');
      expect(link()).toBeNull();
    });
  });

  describe('trang của phiếu', () => {
    async function openMove(view: StockMoveDetailView, state = approval(), lots: object[] = []): Promise<void> {
      await screen.open('/inventory/moves/p1');
      await screen.reply(screen.request('GET', MOVE), view, 3);
      await desk(view, state, lots);
    }
    async function desk(view: StockMoveDetailView, state = approval(), lots: object[] = []): Promise<void> {
      await screen.reply(screen.request('GET', `/api/documents/${view.documentType}/${view.id}/approval`), {
        ...state,
        status: view.status,
      });
      await screen.reply(screen.request('GET', `/api/stock-moves/${view.id}/history`), []);
      for (const checks of screen.pending(`/api/stock-moves/${view.id}/lot-checks`)) {
        await screen.reply(checks, lots);
      }
      await screen.nameLabels();
    }
    const KEEPS = ['inventory.stock-move:read', 'inventory.stock-move:approve'];

    it('xác nhận: câu hỏi nói rõ kho đổi thế nào; giá chỉ hiện khi có quyền', async () => {
      start(KEEPS);
      await openMove(move({ status: 'PENDING_APPROVAL' }));
      expect(screen.text()).not.toContain('5.000.000');
      expect(screen.text('dl')).toContain('Đơn mua');
      expect(screen.root().querySelector('dl a')).toBeNull();
      await screen.click('Xác nhận');
      const [question] = screen.notifier.questions;
      expect(question?.title).toBe('Xác nhận phiếu nhập kho?');
      expect(question?.message).toContain('Nhập 1.000 tên-cai tên-ghe vào tên-kho1.');
      const sent = screen.request('POST', `${MOVE}/approve`);
      expect(sent.request.headers.get('If-Match')).toBe('"3"');
      const posted = move({ status: 'POSTED', docNo: 'PNK-2026-000001' });
      await screen.reply(sent, posted, 4);
      await desk(posted);
      expect(screen.notifier.infos).toContain('Đã xác nhận phiếu nhập kho');
      expect(screen.text('h1')).toContain('PNK-2026-000001');
    });

    it('người có quyền xem giá vốn thấy đơn giá và giá trị', async () => {
      start([...KEEPS, 'inventory.cost:read']);
      await openMove(move({ status: 'POSTED' }));
      expect(screen.text()).toContain('5.000.000');
    });

    it('lõi chờ kết luận kiểm tra thì nói chờ bộ phận chất lượng', async () => {
      start(KEEPS);
      await openMove(move({ status: 'PENDING_APPROVAL' }));
      await screen.click('Xác nhận');
      await screen.problem(screen.request('POST', `${MOVE}/approve`), 409, 'MEP-QMS-INSPECTION-REQUIRED');
      expect(screen.text('[data-testid="move-inspection"]')).toContain('Chờ bộ phận chất lượng kiểm');
    });

    it('trả về: mời ghi số thực tế, không còn báo là lần sau không duyệt được', async () => {
      start(KEEPS);
      await openMove(move({ status: 'PENDING_APPROVAL' }));
      screen.notifier.answer = { comment: 'Thực nhận 990' };
      await screen.click('Trả về Nháp');
      const [question] = screen.notifier.questions;
      expect(question?.message).toContain('ghi rõ số thực tế');
      expect(question?.message).not.toContain('không duyệt được');
      expect(screen.request('POST', `${MOVE}/return`).request.body).toEqual({ comment: 'Thực nhận 990' });
    });

    it('phiếu xuất lấy khác lô nên lấy thì người xác nhận thấy ngay', async () => {
      start(KEEPS);
      await openMove(
        move({ documentType: 'STOCK_ISSUE', direction: 'ISSUE', moveType: 'SALES', status: 'PENDING_APPROVAL' }),
        approval(),
        [
          { lineId: 'l1', lineNo: 1, lotIssue: 'SKIPPED_EARLIER', skippedLotId: 'x', skippedLotNo: 'L1' },
          { lineId: 'l2', lineNo: 2, lotIssue: 'EXPIRED', skippedLotId: null, skippedLotNo: null },
        ],
      );
      expect(screen.text('[data-testid="move-lots"]')).toContain('Dòng 1: còn lô phải lấy trước: L1.');
      expect(screen.text('[data-testid="move-lots"]')).toContain('Dòng 2: lô đã hết hạn dùng.');
    });

    it('sửa bản nháp: hỏi lại phần còn lại của đơn, giữ số đã ghi, lưu với If-Match', async () => {
      start();
      const saved = move({ lines: [line({ itemId: 'thep', uomId: 'cuon', quantity: '6', rejectedQuantity: '1' })] });
      await openMove(saved);
      await screen.click('Sửa');
      await screen.reply(screen.request('GET', DRAFT), draft());
      expect(cell(0, 'quantity').value).toBe('6');
      expect(cell(0, 'rejectedQuantity').value).toBe('1');
      expect(cellText(0, 'remaining')).toBe('10');
      await screen.type(cell(0, 'quantity'), '5');
      await screen.click('Lưu nháp');
      const sent = screen.request('PUT', MOVE);
      expect(sent.request.headers.get('If-Match')).toBe('"3"');
      expect(sent.request.body).toMatchObject({
        docDate: '2026-12-29',
        note: 'Nhập mua theo DMH-2026-000012',
        lines: [{ sourceLineId: 's1', quantity: '5', rejectedQuantity: '1' }],
      });
      await screen.reply(sent, saved, 4);
      expect(screen.notifier.infos).toContain('Đã lưu nháp');
      expect(cell(0, 'quantity')).toBeNull();
    });

    it('sửa phiếu xuất: chỗ đã lưu mà nay hết trong gợi ý vẫn đọc được và được giữ', async () => {
      start();
      const saved = move({
        documentType: 'STOCK_ISSUE',
        direction: 'ISSUE',
        moveType: 'SALES',
        sourceDocType: 'SALES_ORDER',
        sourceDocId: 'db1',
        lines: [
          line({ itemId: 'son', uomId: 'hop', quantity: '12', baseQuantity: '12', lotNo: 'L0', locationId: 'o9' }),
        ],
      });
      await openMove(saved);
      await screen.click('Sửa');
      await screen.reply(screen.request('GET', DRAFT), issueDraft());
      await screen.reply(screen.request('GET', PICKS), { warehouseId: 'kho1', demands: [], lines: [spot('L1', '30')] });
      expect(cell(0, 'place').value).toBe('o9|L0');
      expect(cellText(0, 'place')).toContain('Lô này không còn hàng để lấy');
      await screen.click('Lưu nháp');
      expect(screen.request('PUT', MOVE).request.body).toMatchObject({
        lines: [{ sourceLineId: 's1', uomId: 'hop', quantity: '12', lotNo: 'L0', locationId: 'o9' }],
      });
    });

    it('đơn đã đóng thì chưa sửa được phiếu, báo lý do của lõi', async () => {
      start();
      await openMove(move());
      await screen.click('Sửa');
      await screen.problem(screen.request('GET', DRAFT), 409, 'MEP-PUR-ORDER-NOT-OPEN');
      expect(screen.notifier.errors).toContain('Chưa sửa được phiếu');
      expect(screen.buttons()).toContain('Sửa');
    });

    it('xuất dùng chung qua 242: hiện lịch phân bổ, báo trước là không đảo được', async () => {
      start(KEEPS.concat('inventory.stock-move:create'));
      const overhead = {
        expenseAccount: '2421',
        orgUnitId: 'xuong',
        allocationMonths: 12,
        allocationStart: '2027-01-01',
        allocationExpenseAccount: '6273',
      };
      const issue = (extra: Partial<StockMoveDetailView>) =>
        move({
          documentType: 'STOCK_ISSUE',
          direction: 'ISSUE',
          moveType: 'OVERHEAD',
          sourceDocType: null,
          sourceDocId: null,
          partnerType: null,
          partnerId: null,
          lines: [line({ sourceLineId: null, overhead })],
          ...extra,
        });
      await openMove(issue({ status: 'POSTED', docNo: 'PXK-2026-000003' }));
      expect(cellText(0, 'schedule')).toBe('12 tháng từ 01/2027 vào 6273');
      expect(screen.text('[data-testid="move-deferred"]')).toContain('không lập phiếu đảo được');
      expect(screen.buttons()).not.toContain('Lập phiếu đảo');
    });

    it('phiếu nhập có lô thì in được tem lô, kể cả khi còn chờ xác nhận', async () => {
      start([...KEEPS, 'inventory.stock-balance:read']);
      await openMove(move({ status: 'PENDING_APPROVAL', lines: [line({ lotId: 'l9', lotNo: 'L9' })] }));
      expect(screen.root().querySelector('a[href="/inventory/labels?stockMoveId=p1"]')).not.toBeNull();
    });

    it('phiếu của xưởng và phiếu đảo không có nút sửa', async () => {
      start();
      await openMove(move({ moveType: 'PRODUCTION_RECEIPT', sourceDocType: 'PRODUCTION_ORDER' }));
      expect(screen.buttons()).not.toContain('Sửa');
      expect(screen.buttons()).toContain('Gửi duyệt');
      await screen.go('/inventory/moves/p2');
      const reversal = move({ id: 'p2', reversalOfId: 'p1' });
      await screen.reply(screen.request('GET', '/api/stock-moves/p2'), reversal);
      await desk(reversal);
      expect(screen.buttons()).not.toContain('Sửa');
      expect(screen.text()).toContain('Nhập mua (phiếu đảo)');
      expect(screen.root().querySelector('dl a')?.getAttribute('href')).toBe('/inventory/moves/p1');
    });

    it('lập phiếu đảo: hỏi lý do rồi chuyển sang phiếu vừa lập; phiếu đã đảo thì không còn nút', async () => {
      start();
      await openMove(move({ status: 'POSTED', docNo: 'PNK-2026-000001' }));
      screen.notifier.answer = { comment: 'Nhập nhầm kho' };
      await screen.click('Lập phiếu đảo');
      const sent = screen.request('POST', `${MOVE}/reverse`);
      expect(sent.request.body).toEqual({ docDate: null, note: 'Nhập nhầm kho' });
      await screen.reply(sent, move({ id: 'p2', reversalOfId: 'p1' }), 1, 201);
      expect(url()).toBe('/inventory/moves/p2');
      for (const again of screen.pending('/api/stock-moves/p2')) {
        await screen.reply(again, move({ id: 'p2', reversalOfId: 'p1' }));
      }
      await screen.go('/inventory/moves/p1');
      const reversed = move({ status: 'POSTED', docNo: 'PNK-2026-000001', reversedById: 'p2' });
      await screen.reply(screen.request('GET', MOVE), reversed);
      await desk(reversed);
      expect(screen.buttons()).not.toContain('Lập phiếu đảo');
    });
  });

  describe('bản in', () => {
    const openPrintable = async (view: StockMoveDetailView) => {
      start(['inventory.stock-move:read']);
      await screen.open('/inventory/moves/p1');
      await screen.reply(screen.request('GET', MOVE), view, 3);
    };

    it('phiếu xuất bán có thêm biên bản giao hàng; hai nút hỏi hai mẫu', async () => {
      await openPrintable(move({ direction: 'ISSUE', documentType: 'STOCK_ISSUE', moveType: 'SALES' }));
      await screen.click('Tải bản in');
      expect(screen.request('GET', `${MOVE}/pdf`).request.params.get('form')).toBe('VOUCHER');
      await screen.click('Biên bản giao hàng');
      const delivery = screen.request('GET', `${MOVE}/pdf`);
      expect(delivery.request.params.get('form')).toBe('DELIVERY_NOTE');
      expect(delivery.request.responseType).toBe('arraybuffer');
    });

    it('phiếu nhập và phiếu đảo của lần xuất bán thì không có biên bản giao hàng', async () => {
      await openPrintable(move());
      expect(screen.buttons()).toContain('Tải bản in');
      expect(screen.buttons()).not.toContain('Biên bản giao hàng');
      screen.dispose();
      await openPrintable(move({ moveType: 'SALES', direction: 'ISSUE', reversalOfId: 'p0' }));
      expect(screen.buttons()).not.toContain('Biên bản giao hàng');
    });
  });
});
