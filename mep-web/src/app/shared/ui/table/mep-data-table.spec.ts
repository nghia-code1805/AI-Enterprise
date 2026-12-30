import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { provideRouter, Router } from '@angular/router';
import { ApiClient } from '@api/api-client';
import { of } from 'rxjs';
import { Table } from 'primeng/table';
import type { TableLazyLoadEvent } from 'primeng/types/table';
import { provideMepUi } from '../provide-mep-ui';
import { quietPrimeLicense } from '../testing/quiet-prime-license';
import { MepColumn, MepDataTable, MepPageChange } from './mep-data-table';

interface Row {
  id: string;
  code: string;
  total: string | null;
  qty: string | null;
  day: string | null;
  status: string | null;
}

const COLUMNS: MepColumn<Row>[] = [
  { field: 'code', header: 'Mã', type: 'text', sortable: true },
  { field: 'total', header: 'Thành tiền', type: 'money', sortable: true },
  { field: 'qty', header: 'Số lượng', type: 'quantity' },
  { field: 'day', header: 'Ngày', type: 'date' },
  { field: 'status', header: 'Trạng thái', type: 'status' },
];

function row(n: number, extra: Partial<Row> = {}): Row {
  return {
    id: `id-${String(n)}`,
    code: `SO-${String(n).padStart(3, '0')}`,
    total: '1250000',
    qty: '12.5',
    day: '2026-11-30',
    status: 'PENDING_APPROVAL',
    ...extra,
  };
}

interface Harness {
  fixture: ComponentFixture<MepDataTable<Row>>;
  host: HTMLElement;
  pages: MepPageChange[];
  sorts: string[];
  set(name: string, value: unknown): Promise<void>;
  lazy(event: Partial<TableLazyLoadEvent>): void;
  table(): Table;
}

async function render(inputs: Record<string, unknown> = {}): Promise<Harness> {
  const fixture = TestBed.createComponent<MepDataTable<Row>>(MepDataTable);
  const pages: MepPageChange[] = [];
  const sorts: string[] = [];
  fixture.componentInstance.pageChange.subscribe((e) => pages.push(e));
  fixture.componentInstance.sortChange.subscribe((e) => sorts.push(e));
  const all: Record<string, unknown> = {
    columns: COLUMNS,
    rows: [row(1), row(2)],
    totalItems: 2,
    page: 0,
    size: 20,
    sort: null,
    loading: false,
    ...inputs,
  };
  for (const [name, value] of Object.entries(all)) {
    fixture.componentRef.setInput(name, value);
  }
  await fixture.whenStable();
  const table = () => fixture.debugElement.query(By.directive(Table)).componentInstance as Table;
  return {
    fixture,
    host: fixture.nativeElement as HTMLElement,
    pages,
    sorts,
    async set(name, value) {
      fixture.componentRef.setInput(name, value);
      await fixture.whenStable();
    },
    lazy(event) {
      table().onLazyLoad.emit({ first: 0, rows: 20, ...event } as TableLazyLoadEvent);
    },
    table,
  };
}

const text = (el: Element | null | undefined): string => (el?.textContent ?? '').replace(/\s+/g, ' ').trim();

describe('mep-data-table', () => {
  let restoreLicense: () => void;

  beforeEach(() => {
    restoreLicense = quietPrimeLicense();
    TestBed.configureTestingModule({ providers: [provideMepUi(), provideRouter([])] });
  });

  afterEach(() => {
    TestBed.resetTestingModule();
    document.body.replaceChildren();
    restoreLicense();
  });

  describe('hiển thị', () => {
    it('hiện tiêu đề cột và từng dòng', async () => {
      const { host } = await render();
      const headers = Array.from(host.querySelectorAll('thead th')).map((th) => text(th));
      expect(headers).toEqual(['Mã', 'Thành tiền', 'Số lượng', 'Ngày', 'Trạng thái']);
      const firstRow = Array.from(host.querySelectorAll('tbody tr:first-child td'));
      expect(text(firstRow[0])).toBe('SO-001');
      expect(host.querySelectorAll('tbody tr')).toHaveLength(2);
    });

    it('định dạng theo kiểu cột: tiền, số lượng, ngày, trạng thái', async () => {
      const { host } = await render();
      const cells = Array.from(host.querySelectorAll('tbody tr:first-child td')).map((td) => text(td));
      expect(cells[1]).toBe('1.250.000');
      expect(cells[2]).toBe('12,5');
      expect(cells[3]).toBe('30/11/2026');
      expect(cells[4]).toBe('Chờ duyệt');
    });

    it('số tiền vượt 2^53 giữ nguyên từng chữ số (không qua number)', async () => {
      const { host } = await render({ rows: [row(1, { total: '9007199254740993' })] });
      expect(text(host.querySelector('tbody tr td:nth-child(2)'))).toBe('9.007.199.254.740.993');
    });

    it('ô tiền và số lượng căn phải, chữ số cùng bề rộng; ô chữ không', async () => {
      const { host } = await render();
      const tds = host.querySelectorAll('tbody tr:first-child td');
      expect(tds[1]?.classList.contains('mep-cell-numeric')).toBe(true);
      expect(tds[2]?.classList.contains('mep-cell-numeric')).toBe(true);
      expect(tds[0]?.classList.contains('mep-cell-numeric')).toBe(false);
      expect(host.querySelector('thead th:nth-child(2)')?.classList.contains('mep-cell-numeric')).toBe(true);
    });

    it('số âm có class mep-negative và dấu trừ', async () => {
      const { host } = await render({ rows: [row(1, { total: '-500' })] });
      const cell = host.querySelector('tbody tr td:nth-child(2) .mep-value');
      expect(text(cell)).toBe('-500');
      expect(cell?.classList.contains('mep-negative')).toBe(true);
    });

    it('giá trị null, undefined, rỗng hiện — (không phải lỗi)', async () => {
      const { host } = await render({ rows: [row(1, { total: null, qty: '', day: null, status: null })] });
      const cells = Array.from(host.querySelectorAll('tbody tr td')).map((td) => text(td));
      expect(cells).toEqual(['SO-001', '—', '—', '—', '—']);
      expect(host.querySelector('.mep-invalid')).toBeNull();
    });

    it('một ô sai định dạng hiện — (mep-invalid) và không làm hỏng các ô khác', async () => {
      const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
      const { host } = await render({ rows: [row(1, { total: 'abc', day: 'không phải ngày' }), row(2)] });
      const first = Array.from(host.querySelectorAll('tbody tr:first-child td'));
      expect(text(first[0])).toBe('SO-001');
      expect(text(first[1])).toBe('—');
      expect(first[1]?.querySelector('.mep-invalid')).not.toBeNull();
      expect(text(first[2])).toBe('12,5');
      expect(text(first[3])).toBe('—');
      expect(text(host.querySelector('tbody tr:nth-child(2) td:nth-child(2)'))).toBe('1.250.000');
      // Không chép giá trị gốc vào log.
      expect(JSON.stringify(error.mock.calls)).not.toContain('abc');
      error.mockRestore();
    });

    it('ô tiền không phải chuỗi (số JS lọt vào) bị coi là sai định dạng, không ép sang chuỗi', async () => {
      const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
      const { host } = await render({ rows: [{ ...row(1), total: 1250000 }] });
      expect(text(host.querySelector('tbody tr td:nth-child(2)'))).toBe('—');
      error.mockRestore();
    });

    it('trạng thái lạ hiện "Không rõ"', async () => {
      const { host } = await render({ rows: [row(1, { status: 'ARCHIVED' })] });
      expect(text(host.querySelector('tbody tr td:nth-child(5)'))).toBe('Không rõ');
    });

    it('tên trường lồng nhau (a.b) đọc được; tên nguyên thủy như __proto__ không lọt vào', async () => {
      interface Nested {
        id: string;
        customer: { name: string };
      }
      const fixture = TestBed.createComponent<MepDataTable<Nested>>(MepDataTable);
      fixture.componentRef.setInput('columns', [
        { field: 'customer.name', header: 'Khách' },
        { field: '__proto__', header: 'Lạ' },
        { field: 'constructor', header: 'Hàm' },
      ]);
      fixture.componentRef.setInput('rows', [{ id: '1', customer: { name: 'Công ty A' } }]);
      fixture.componentRef.setInput('totalItems', 1);
      await fixture.whenStable();
      const cells = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('tbody td')).map((td) =>
        text(td),
      );
      expect(cells).toEqual(['Công ty A', '—', '—']);
    });

    it('văn bản trong ô là văn bản thuần (HTML không được diễn giải)', async () => {
      const { host } = await render({ rows: [row(1, { code: '<img src=x onerror=alert(1)>' })] });
      expect(host.querySelector('img')).toBeNull();
      expect(text(host.querySelector('tbody td'))).toBe('<img src=x onerror=alert(1)>');
    });

    it('không có dòng: hiện "Không có dữ liệu" trải hết các cột', async () => {
      const { host } = await render({ rows: [], totalItems: 0 });
      const cell = host.querySelector('tbody td');
      expect(text(cell)).toBe('Không có dữ liệu');
      expect(cell?.getAttribute('colspan')).toBe('5');
    });

    it('đang tải mà chưa có dòng: hiện lớp phủ tải, không hiện "Không có dữ liệu" (chưa biết là rỗng)', async () => {
      // PrimeNG chỉ dựng #emptymessage khi isEmpty() && !loading() (primeng-table: bodyContext, TableBody), nên dưới lớp phủ
      // tải không có thông điệp rỗng; spec này ghi nhận hành vi đó chứ không phải một ẩn giấu của ta.
      const { host } = await render({ rows: [], totalItems: 0, loading: true });
      expect(host.querySelector('.p-datatable-mask')).not.toBeNull();
      expect(host.textContent).not.toContain('Không có dữ liệu');
    });

    it('loading: có lớp phủ tải của PrimeNG và aria-busy', async () => {
      const { host, set } = await render({ loading: true });
      expect(host.querySelector('section')?.getAttribute('aria-busy')).toBe('true');
      expect(host.querySelector('.p-datatable-mask')).not.toBeNull();
      await set('loading', false);
      expect(host.querySelector('section')?.getAttribute('aria-busy')).toBe('false');
      expect(host.querySelector('.p-datatable-mask')).toBeNull();
    });

    it('label đặt aria-label cho vùng bảng', async () => {
      const { host } = await render({ label: 'Danh sách đơn bán' });
      expect(host.querySelector('section')?.getAttribute('aria-label')).toBe('Danh sách đơn bán');
    });

    it('dòng được theo dõi theo id: đổi thứ tự không dựng lại phần tử', async () => {
      const { host, set } = await render({ rows: [row(1), row(2)] });
      const before = Array.from(host.querySelectorAll('tbody tr'));
      await set('rows', [row(2), row(1)]);
      const after = Array.from(host.querySelectorAll('tbody tr'));
      expect(after[0]).toBe(before[1]);
      expect(after[1]).toBe(before[0]);
    });

    it('dòng không có id vẫn hiện (theo vị trí)', async () => {
      const { host } = await render({ rows: [{ code: 'A' }, { code: 'B' }] });
      expect(host.querySelectorAll('tbody tr')).toHaveLength(2);
    });
  });

  describe('phân trang (lazy)', () => {
    it('rowsPerPageOptions là 20, 50, 100, 200 (lõi chặn size > 200)', async () => {
      const { table } = await render({ totalItems: 500 });
      expect(table().rowsPerPageOptions()).toEqual([20, 50, 100, 200]);
    });

    it('first của bảng là page × size, rows là size, totalRecords là totalItems', async () => {
      const { table } = await render({ totalItems: 500, page: 3, size: 50 });
      expect(table().first()).toBe(150);
      expect(table().rows()).toBe(50);
      expect(table().totalRecords()).toBe(500);
      expect(table().lazy()).toBe(true);
    });

    it('onLazyLoad { first: 40, rows: 20 } → pageChange { page: 2, size: 20 }', async () => {
      const { lazy, pages, sorts } = await render({ totalItems: 100 });
      lazy({ first: 40, rows: 20 });
      expect(pages).toEqual([{ page: 2, size: 20 }]);
      expect(sorts).toEqual([]);
    });

    it('đổi số dòng mỗi trang: { first: 0, rows: 50 } → pageChange { page: 0, size: 50 }', async () => {
      const { lazy, pages } = await render({ totalItems: 100, page: 2, size: 20 });
      lazy({ first: 0, rows: 50 });
      expect(pages).toEqual([{ page: 0, size: 50 }]);
    });

    it('trang là phép chia nguyên: first không chia hết cho rows thì lấy phần nguyên', async () => {
      const { lazy, pages } = await render({ totalItems: 100 });
      lazy({ first: 45, rows: 20 });
      expect(pages).toEqual([{ page: 2, size: 20 }]);
    });

    it('sự kiện lazy đầu tiên của PrimeNG (trùng đầu vào) không phát pageChange', async () => {
      const { lazy, pages, sorts } = await render({ totalItems: 100, page: 2, size: 20 });
      lazy({ first: 40, rows: 20 });
      expect(pages).toEqual([]);
      expect(sorts).toEqual([]);
    });

    it('PrimeNG không tự phát sự kiện lazy lúc khởi tạo (lazyLoadOnInit tắt): màn hình tự tải trang đầu', async () => {
      const { pages, sorts, table } = await render({ totalItems: 100, page: 1, size: 50 });
      expect(table().lazyLoadOnInit()).toBe(false);
      expect(pages).toEqual([]);
      expect(sorts).toEqual([]);
    });

    it('rows = 0, âm, không phải số nguyên hoặc thiếu: bỏ qua, không chia cho 0', async () => {
      const { lazy, pages } = await render({ totalItems: 100 });
      lazy({ first: 40, rows: 0 });
      lazy({ first: 40, rows: -20 });
      lazy({ first: 40, rows: 2.5 });
      lazy({ first: 40, rows: undefined });
      expect(pages).toEqual([]);
    });

    it('first thiếu hoặc không hợp lệ được coi là 0; first âm bị bỏ qua', async () => {
      const { lazy, pages } = await render({ totalItems: 100, page: 1, size: 20 });
      lazy({ first: undefined, rows: 20 });
      lazy({ first: -20, rows: 20 });
      expect(pages).toEqual([{ page: 0, size: 20 }]);
    });

    it('bấm trang kế trên giao diện phát pageChange { page: 1, size: 20 }', async () => {
      const { host, pages, fixture } = await render({ totalItems: 100 });
      const next = host.querySelector<HTMLButtonElement>('.p-paginator-next');
      expect(next).not.toBeNull();
      next?.click();
      await fixture.whenStable();
      expect(pages).toEqual([{ page: 1, size: 20 }]);
    });

    it('không có dòng nào thì không hiện thanh phân trang', async () => {
      const { host } = await render({ rows: [], totalItems: 0 });
      expect(host.querySelector('.p-paginator')).toBeNull();
    });

    it('có dòng thì thanh phân trang hiện tổng bằng tiếng Việt', async () => {
      const { host } = await render({ totalItems: 100 });
      expect(text(host.querySelector('.p-paginator'))).toContain('1–20 / 100');
    });
  });

  describe('sắp xếp', () => {
    it('sắp giảm → sortChange "code,desc"', async () => {
      const { lazy, sorts, pages } = await render({ totalItems: 100, page: 2 });
      lazy({ first: 0, rows: 20, sortField: 'code', sortOrder: -1 });
      expect(sorts).toEqual(['code,desc']);
      // Đổi thứ tự luôn về trang đầu và kho tự làm việc đó (setSort): chỉ phát một sự kiện.
      expect(pages).toEqual([]);
    });

    it('sắp tăng → sortChange "code,asc"', async () => {
      const { lazy, sorts } = await render({ totalItems: 100 });
      lazy({ sortField: 'code', sortOrder: 1 });
      expect(sorts).toEqual(['code,asc']);
    });

    it('thứ tự trùng đầu vào thì không phát lại', async () => {
      const { lazy, sorts } = await render({ totalItems: 100, sort: 'code,desc' });
      lazy({ sortField: 'code', sortOrder: -1 });
      expect(sorts).toEqual([]);
    });

    it.each([
      ['sortOrder 0', { sortField: 'code', sortOrder: 0 }],
      ['sortOrder null', { sortField: 'code', sortOrder: null }],
      ['sortField null', { sortField: null, sortOrder: 1 }],
      ['sortField rỗng', { sortField: '', sortOrder: 1 }],
      ['không sắp xếp', {}],
    ])('bỏ sắp xếp (%s) không phát sortChange', async (_name, event) => {
      const { lazy, sorts } = await render({ totalItems: 100, sort: 'code,asc' });
      lazy(event as Partial<TableLazyLoadEvent>);
      expect(sorts).toEqual([]);
    });

    it('cột không sortable hoặc trường lạ không bao giờ thành sortChange', async () => {
      const { lazy, sorts } = await render({ totalItems: 100 });
      lazy({ sortField: 'qty', sortOrder: 1 });
      lazy({ sortField: 'khong.ton.tai', sortOrder: 1 });
      lazy({ sortField: 'code,desc; drop table', sortOrder: 1 });
      expect(sorts).toEqual([]);
    });

    it('sortOrder lạ (không phải 1 hoặc -1) bị bỏ qua', async () => {
      const { lazy, sorts } = await render({ totalItems: 100 });
      lazy({ sortField: 'code', sortOrder: 2 });
      lazy({ sortField: 'code', sortOrder: 0.5 });
      expect(sorts).toEqual([]);
    });

    it('chỉ cột sortable có aria-sort; cột sắp xếp hiện đúng hướng', async () => {
      const { host } = await render({ totalItems: 100, sort: 'code,desc' });
      const ths = Array.from(host.querySelectorAll('thead th'));
      expect(ths.map((th) => th.getAttribute('aria-sort'))).toEqual(['descending', 'none', null, null, null]);
    });

    it('đổi đầu vào sort thì aria-sort theo kịp', async () => {
      const { host, set } = await render({ totalItems: 100, sort: 'code,desc' });
      await set('sort', 'total,asc');
      const ths = Array.from(host.querySelectorAll('thead th'));
      expect(ths.map((th) => th.getAttribute('aria-sort'))).toEqual(['none', 'ascending', null, null, null]);
      await set('sort', null);
      expect(Array.from(host.querySelectorAll('thead th')).map((th) => th.getAttribute('aria-sort'))).toEqual([
        'none',
        'none',
        null,
        null,
        null,
      ]);
    });

    it('sort không có hướng ("code") coi là tăng', async () => {
      const { host } = await render({ totalItems: 100, sort: 'code' });
      expect(host.querySelector('thead th')?.getAttribute('aria-sort')).toBe('ascending');
    });

    it('bấm tiêu đề cột sortable trên giao diện phát sortChange; bấm lần nữa (sau khi nhận sort) đảo hướng', async () => {
      const { host, sorts, set, fixture } = await render({ totalItems: 100 });
      const th = host.querySelector<HTMLElement>('thead th');
      th?.click();
      await fixture.whenStable();
      expect(sorts).toEqual(['code,asc']);
      await set('sort', 'code,asc');
      th?.click();
      await fixture.whenStable();
      expect(sorts).toEqual(['code,asc', 'code,desc']);
    });

    it('bấm tiêu đề cột không sortable không làm gì và không focus được bằng bàn phím', async () => {
      const { host, sorts, fixture } = await render({ totalItems: 100 });
      const th = host.querySelector<HTMLElement>('thead th:nth-child(3)');
      expect(th?.getAttribute('tabindex')).toBeNull();
      th?.click();
      await fixture.whenStable();
      expect(sorts).toEqual([]);
    });

    it('tiêu đề sortable bấm được bằng bàn phím (tabindex 0)', async () => {
      const { host } = await render({ totalItems: 100 });
      expect(host.querySelector('thead th')?.getAttribute('tabindex')).toBe('0');
    });
  });

  describe('mở chi tiết', () => {
    const linked = { rowLink: (r: Row) => `/don/${r.id}` };
    const cellOf = (host: HTMLElement, column: number) =>
      host.querySelector(`tbody tr:first-child td:nth-child(${String(column)})`) as HTMLElement;

    async function open() {
      const harness = await render(linked);
      const go = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
      const tab = vi.spyOn(window, 'open').mockReturnValue(null);
      return { ...harness, go, tab };
    }

    afterEach(() => vi.restoreAllMocks());

    it('ô đầu chưa có giá trị mà cột khai emptyText thì chữ đó là liên kết', async () => {
      const columns: MepColumn<Row>[] = [{ field: 'day', header: 'Số', emptyText: 'Chưa có số' }];
      const { host } = await render({ ...linked, columns, rows: [row(1, { day: null })] });
      expect(cellOf(host, 1).querySelector('a')?.textContent).toBe('Chưa có số');
    });

    it('ô đầu là id tra tên (kiểu ref) thì tên đó là liên kết', async () => {
      TestBed.overrideProvider(ApiClient, { useValue: { get: () => of([]) } });
      const columns: MepColumn<Row>[] = [{ field: 'id', header: 'Mặt hàng', type: 'ref', refKind: 'ITEM' }];
      const { host } = await render({ ...linked, columns });
      expect(cellOf(host, 1).querySelector('a')?.getAttribute('href')).toBe('/don/id-1');
    });

    it('ô đầu là liên kết thật; không có rowLink thì không', async () => {
      const { host } = await render(linked);
      expect(cellOf(host, 1).querySelector('a')?.getAttribute('href')).toBe('/don/id-1');
      const plain = await render();
      expect(plain.host.querySelector('a')).toBeNull();
    });

    it('bấm chỗ khác của dòng thì mở cùng tab; giữ Ctrl hoặc bấm giữa thì mở tab mới', async () => {
      const { host, go, tab } = await open();
      const cell = cellOf(host, 2);
      cell.dispatchEvent(new MouseEvent('click', { bubbles: true }));
      expect(go).toHaveBeenCalledExactlyOnceWith('/don/id-1');
      cell.dispatchEvent(new MouseEvent('click', { bubbles: true, ctrlKey: true }));
      cell.dispatchEvent(new MouseEvent('auxclick', { bubbles: true, button: 1 }));
      expect(tab).toHaveBeenCalledTimes(2);
      expect(tab).toHaveBeenCalledWith('/don/id-1', '_blank', 'noopener');
      expect(go).toHaveBeenCalledOnce();
    });

    it('bấm phải, hoặc đang bôi đen chữ, thì không mở', async () => {
      const { host, go, tab } = await open();
      const cell = cellOf(host, 2);
      cell.dispatchEvent(new MouseEvent('auxclick', { bubbles: true, button: 2 }));
      vi.spyOn(window, 'getSelection').mockReturnValue({ toString: () => 'SO-001' } as Selection);
      cell.dispatchEvent(new MouseEvent('click', { bubbles: true }));
      expect(go).not.toHaveBeenCalled();
      expect(tab).not.toHaveBeenCalled();
    });
  });

  describe('không có dòng nào', () => {
    const empty = { rows: [], totalItems: 0, emptyText: 'Chưa có đơn nào.' };

    it('ba lý do khác nhau, mỗi lý do một câu và đúng nút', async () => {
      const { host, set, fixture } = await render(empty);
      const cleared = vi.fn();
      const retried = vi.fn();
      fixture.componentInstance.clearFilter.subscribe(cleared);
      fixture.componentInstance.retry.subscribe(retried);
      const body = () => host.querySelector('tbody') as HTMLElement;
      expect(text(body())).toBe('Chưa có đơn nào.');

      await set('filtered', true);
      expect(text(body())).toContain('Không có kết quả với bộ lọc này');
      body().querySelector('button')?.click();
      expect(cleared).toHaveBeenCalledOnce();

      await set('error', 'Hệ thống đang bận.');
      expect(text(body())).toContain('Không tải được danh sách. Hệ thống đang bận.');
      expect(body().querySelector('[role=alert]')).not.toBeNull();
      body().querySelector('button')?.click();
      expect(retried).toHaveBeenCalledOnce();
    });

    it('tải lại lỗi mà còn dòng cũ: giữ dòng và báo ở trên', async () => {
      const { host } = await render({ error: 'Mất mạng.' });
      expect(host.querySelectorAll('tbody tr')).toHaveLength(2);
      expect(text(host.querySelector('[role=alert]'))).toContain('có thể đã cũ. Mất mạng.');
    });
  });

  it('cột tag và ref: nhãn theo bảng, giá trị lạ là "Không rõ", id thành mã và tên', async () => {
    TestBed.overrideProvider(ApiClient, {
      useValue: { get: () => of([{ id: 'k1', code: 'KH-1', name: 'Cơ khí A', inactive: false }]) },
    });
    const { host, fixture } = await render({
      columns: [
        { field: 'code', header: 'Khách', type: 'ref', refKind: 'CUSTOMER' },
        { field: 'status', header: 'TT', type: 'tag', tags: { ACTIVE: { label: 'Đang dùng', tone: 'good' } } },
      ],
      rows: [row(1, { code: 'k1', status: 'ACTIVE' }), row(2, { code: 'k1', status: 'toString' })],
    });
    await new Promise((resolve) => setTimeout(resolve));
    await fixture.whenStable();
    const rows = Array.from(host.querySelectorAll('tbody tr')).map((tr) => text(tr));
    expect(rows[0]).toContain('KH-1 · Cơ khí A');
    expect(rows[0]).toContain('Đang dùng');
    expect(rows[1]).toContain('Không rõ');
  });
});
