import type { ImportBatchView, ImportIssueView, ImportKindView } from '@api/generated';
import { MfaGate } from '@core/session';
import { ME, Screen } from '@core/testing/screen';
import { provideMepUi } from '@ui';
import { importKindInfo } from './import-kinds';
import { MAX_FILE_MIB } from './import.store';
import { IMPORT_ROUTES } from './imports.routes';

const ALL = ['read', 'create', 'post', 'cancel'].map((action) => `platform.import-batch:${action}`);
const XLSX = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';

const kind = (code: string, displayName: string): ImportKindView => ({
  kind: code,
  displayName,
  maxRows: 2000,
  columns: [{ name: 'code', required: true, description: 'Mã', example: 'GHE-01' }],
});
const KINDS = [kind('ITEM', 'Mặt hàng'), kind('CUSTOMER', 'Khách hàng'), kind('LOAI_MOI', 'Loại mới')];

const batch = (extra: Partial<ImportBatchView> = {}): ImportBatchView => ({
  id: 'b1',
  kind: 'ITEM',
  fileName: 'mat-hang.xlsx',
  fileFormat: 'XLSX',
  status: 'STAGED',
  totalRows: 2350,
  errorRows: 0,
  committedAt: null,
  createdAt: '2026-12-28T03:00:00Z',
  createdBy: ME,
  ...extra,
});
const page = (items: object[]) => ({ items, page: 0, size: 50, totalItems: items.length, totalPages: 1 });

describe('nhập từ tệp', () => {
  let screen: Screen;
  /** Các quyền đã hỏi hai lớp, và câu trả lời. */
  let asked: string[];
  let allowed: boolean;

  const start = (permissions = ALL) => {
    asked = [];
    allowed = true;
    screen = new Screen([{ path: 'imports', children: IMPORT_ROUTES }], permissions, [
      provideMepUi(),
      {
        provide: MfaGate,
        useValue: {
          ensure: (permission: string) => {
            asked.push(permission);
            return Promise.resolve(allowed);
          },
        },
      },
    ]);
  };
  const replyKinds = () => screen.reply(screen.request('GET', '/api/import-kinds'), KINDS);
  const openBatch = async (view: ImportBatchView) => {
    await screen.open('/imports/b1');
    await replyKinds();
    await screen.reply(screen.request('GET', '/api/import-batches/b1'), view, 3);
  };
  const choose = async (file: File) => {
    const input = screen.root().querySelector<HTMLInputElement>('input[type=file]');
    if (input === null) {
      throw new Error('Không thấy ô chọn tệp');
    }
    Object.defineProperty(input, 'files', { configurable: true, value: [file] });
    input.dispatchEvent(new Event('change'));
    await screen.settle();
  };
  const xlsx = (name = 'mat-hang.xlsx') => new File(['abc'], name);

  beforeEach(() => start());
  afterEach(() => screen.dispose());

  describe('trang đầu', () => {
    it('xếp loại tệp theo nhóm, loại lạ vào "Khác"; danh sách lần nhập hiện tên loại', async () => {
      await screen.open('/imports');
      await replyKinds();
      await screen.reply(screen.request('GET', '/api/import-batches'), page([batch(), batch({ id: 'b2', kind: 'X' })]));
      await screen.nameLabels();
      const groups = screen.root().querySelector('[data-testid=import-kinds]');
      expect(Array.from(groups?.querySelectorAll('h3') ?? []).map((h) => h.textContent)).toEqual(['Danh mục', 'Khác']);
      expect(Array.from(groups?.querySelectorAll('a') ?? []).map((a) => a.getAttribute('href'))).toEqual([
        '/imports/new/ITEM',
        '/imports/new/CUSTOMER',
        '/imports/new/LOAI_MOI',
      ]);
      expect(screen.text('tbody')).toContain('Mặt hàng');
      expect(screen.text('tbody')).toContain(`tên-${ME}`);
    });

    it('chỉ có quyền xem thì không có phần chọn loại', async () => {
      screen.dispose();
      start(['platform.import-batch:read']);
      await screen.open('/imports');
      await replyKinds();
      expect(screen.root().querySelector('[data-testid=import-kinds]')).toBeNull();
      expect(screen.text()).toContain('Các lần nhập');
    });
  });

  describe('chọn tệp', () => {
    beforeEach(async () => {
      await screen.open('/imports/new/ITEM');
      await replyKinds();
    });

    it('nói số dòng tối đa, các cột, điều không đổi được sau khi ghi', () => {
      expect(screen.text('h1')).toBe('Nhập từ tệp: Mặt hàng');
      expect(screen.text()).toContain('tối đa 2.000 dòng, 10 MB');
      expect(screen.text('details tbody')).toContain('GHE-01');
      expect(screen.text('.mep-note')).toContain('không đổi được sau khi ghi');
    });

    it('gửi thẳng nội dung tệp với đúng kiểu, rồi sang trang của lần nhập', async () => {
      await choose(xlsx('Mặt hàng.XLSX'));
      const sent = screen.request('POST', '/api/import-batches');
      expect(sent.request.params.get('kind')).toBe('ITEM');
      expect(sent.request.params.get('fileName')).toBe('Mặt hàng.XLSX');
      expect(sent.request.headers.get('Content-Type')).toBe(XLSX);
      expect(new TextDecoder().decode(sent.request.body as ArrayBuffer)).toBe('abc');
      expect(screen.text('mep-file-drop')).toContain('Đang tải lên và kiểm tra');
      await screen.reply(sent, batch(), 1, 201);
      expect(screen.pending('/api/import-batches/b1')).toHaveLength(1);
    });

    it.each([
      ['mat-hang.xls', 3, 'dạng cũ của Excel'],
      ['mat-hang.pdf', 3, 'Chỉ nhận tệp Excel'],
      ['mat-hang.csv', MAX_FILE_MIB * 1024 * 1024 + 1, 'lớn hơn 10 MB'],
    ])('không gửi %s (%d byte): %s', async (name, size, reason) => {
      const file = xlsx(name);
      Object.defineProperty(file, 'size', { value: size });
      await choose(file);
      expect(screen.pending('/api/import-batches')).toHaveLength(0);
      expect(screen.text('[role=alert]')).toContain(reason);
    });

    it('tệp không đọc được thì nói cách làm, chọn lại được ngay', async () => {
      const file = xlsx();
      file.arrayBuffer = () => Promise.reject(new DOMException('x', 'NotReadableError'));
      await choose(file);
      expect(screen.text('[role=alert]')).toContain('Không đọc được tệp');
      await choose(xlsx());
      expect(screen.pending('/api/import-batches')).toHaveLength(1);
      expect(screen.root().querySelector('[role=alert]')).toBeNull();
    });

    it('tệp đã nạp trước đó thì mở đúng lần nhập ấy', async () => {
      await choose(xlsx());
      await screen.problem(screen.request('POST', '/api/import-batches'), 409, 'MEP-PLT-IMPORT-DUPLICATE-FILE', [
        { field: 'existingBatchId', message: 'b7' },
      ]);
      expect(screen.pending('/api/import-batches/b7')).toHaveLength(1);
      expect(screen.notifier.infos).toEqual(['Tệp này đã được nạp trước đó']);
    });

    it('lõi từ chối cả tệp thì lý do hiện ngay trên trang, không thêm thông báo', async () => {
      await choose(xlsx());
      await screen.problem(screen.request('POST', '/api/import-batches'), 400, 'MEP-PLT-IMPORT-FILE-INVALID');
      expect(screen.text('[role=alert]')).toContain('Chi tiết lỗi');
      expect(screen.notifier.errors).toEqual([]);
    });
  });

  it('loại không có hoặc không có quyền thì nói rõ, không có ô chọn tệp', async () => {
    await screen.open('/imports/new/PAY_INPUT');
    await replyKinds();
    expect(screen.text()).toContain('Không có loại dữ liệu này, hoặc bạn không có quyền tạo nó.');
    expect(screen.root().querySelector('input[type=file]')).toBeNull();
  });

  describe('một lần nhập', () => {
    it('mọi dòng hợp lệ: hỏi rồi ghi với đúng phiên bản, xong thì dẫn tới dữ liệu vừa ghi', async () => {
      await openBatch(batch());
      expect(screen.text()).toContain('Mọi dòng đều hợp lệ');
      expect(screen.pending('/api/import-batches/b1/issues')).toHaveLength(0);
      await screen.click('Ghi 2.350 dòng');
      expect(screen.notifier.questions[0]?.message).toContain('không đổi được');
      const sent = screen.request('POST', '/api/import-batches/b1/commit');
      expect(sent.request.headers.get('If-Match')).toBe('"3"');
      await screen.reply(sent, batch({ status: 'COMMITTED', committedAt: '2026-12-28T03:05:00Z' }), 4);
      expect(screen.text('mep-page-header')).toContain('Đã ghi 2.350 dòng.');
      expect(screen.root().querySelector('.mep-note a')?.getAttribute('href')).toBe('/masterdata/items');
      expect(screen.buttons()).toEqual([]);
    });

    it('có dòng lỗi: không ghi được, hiện từng lỗi; "Nạp tệp khác" hủy lần cũ rồi về ô chọn tệp', async () => {
      const issues: ImportIssueView[] = [
        { rowNo: 14, column: 'base_uom', value: 'Thungg', message: 'không có đơn vị tính này' },
        { rowNo: 92, column: '', value: null, message: 'trùng với dòng 15' },
      ];
      await openBatch(batch({ errorRows: 2 }));
      await screen.reply(screen.request('GET', '/api/import-batches/b1/issues'), page(issues));
      expect(screen.text('mep-page-header')).toContain('2 dòng lỗi nên chưa ghi dòng nào');
      expect(Array.from(screen.root().querySelectorAll('tbody td')).map((cell) => cell.textContent.trim())).toEqual([
        ...['14', 'base_uom', 'Thungg', 'không có đơn vị tính này'],
        ...['92', 'Cả dòng', '—', 'trùng với dòng 15'],
      ]);
      expect(screen.buttons().filter((label) => label.startsWith('Ghi'))).toEqual([]);
      await screen.click('Nạp tệp khác');
      expect(screen.notifier.questions).toEqual([]);
      await screen.reply(screen.request('POST', '/api/import-batches/b1/cancel'), batch({ status: 'CANCELLED' }), 4);
      await replyKinds();
      expect(screen.text('h1')).toBe('Nhập từ tệp: Mặt hàng');
      expect(screen.root().querySelector('input[type=file]')).not.toBeNull();
    });

    it('người khác tải lên: không ghi được, hủy được sau khi hỏi', async () => {
      await openBatch(batch({ createdBy: 'nguoi-khac' }));
      expect(screen.text()).toContain('Chỉ người tải tệp mới ghi được.');
      expect(screen.buttons()).toEqual(['Hủy lần nhập']);
      await screen.click('Hủy lần nhập');
      expect(screen.notifier.questions[0]?.danger).toBe(true);
      await screen.reply(screen.request('POST', '/api/import-batches/b1/cancel'), batch({ status: 'CANCELLED' }), 4);
      expect(screen.text()).toContain('không dòng nào được ghi');
    });

    it('dữ liệu đổi từ lúc nạp: lúc ghi bị từ chối thì nêu từng dòng và cột', async () => {
      await openBatch(batch());
      await screen.click('Ghi 2.350 dòng');
      await screen.problem(screen.request('POST', '/api/import-batches/b1/commit'), 409, 'MEP-PLT-IMPORT-HAS-ERRORS', [
        { field: 'rows[14].code', message: 'mã đã có' },
        { field: 'rows[15]', message: 'trùng' },
      ]);
      expect(Array.from(screen.root().querySelectorAll('.mep-note li')).map((li) => li.textContent.trim())).toEqual([
        'Dòng 14, cột code: mã đã có',
        'Dòng 15: trùng',
      ]);
      expect(screen.text()).not.toContain('Mọi dòng đều hợp lệ');
      expect(screen.buttons()).toContain('Hủy lần nhập');
    });
  });

  describe('loại cần xác thực hai lớp', () => {
    it('chưa xác thực thì chưa tải nội dung dòng lỗi, bấm để thử lại', async () => {
      screen.mfaPermissions.set(['hr.contract:create']);
      allowed = false;
      await openBatch(batch({ kind: 'CONTRACT', errorRows: 1 }));
      expect(asked).toEqual(['hr.contract:create']);
      expect(screen.pending('/api/import-batches/b1/issues')).toHaveLength(0);
      allowed = true;
      await screen.click('Xem các dòng lỗi');
      expect(screen.pending('/api/import-batches/b1/issues')).toHaveLength(1);
    });

    it('loại không cần thì không hỏi', async () => {
      screen.mfaPermissions.set(['hr.contract:create']);
      await openBatch(batch({ errorRows: 1 }));
      expect(asked).toEqual([]);
      expect(screen.pending('/api/import-batches/b1/issues')).toHaveLength(1);
    });
  });

  it('loại lạ có tên trùng thuộc tính của đối tượng không làm hỏng danh mục', () => {
    expect(importKindInfo('constructor').group).toBe('Khác');
  });
});
