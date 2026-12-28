import { TestBed } from '@angular/core/testing';
import { Observable, of, Subject, throwError } from 'rxjs';
import { UpdatesService } from '../updates/updates.service';
import { AllRows, allRows } from './all-rows';
import { PageResult } from './paging';

const pageOf = (items: string[], totalItems: number): PageResult<string> => ({
  items,
  page: 0,
  size: 200,
  totalItems,
  totalPages: 1,
});
const names = (count: number, from = 0) => Array.from({ length: count }, (_, index) => `d${String(from + index)}`);

describe('allRows', () => {
  let changed: () => void;
  const make = (load: (page: { page: number; size: number }) => Observable<PageResult<string>>) => {
    TestBed.configureTestingModule({
      providers: [
        {
          provide: UpdatesService,
          useValue: {
            watch: (_topic: string, listener: { changed: () => void }) => {
              changed = listener.changed;
              return () => undefined;
            },
          },
        },
      ],
    });
    return TestBed.runInInjectionContext((): AllRows<string> => allRows({ topic: 't', load }));
  };

  afterEach(() => vi.useRealTimers());

  it('ghép các trang theo thứ tự cho tới khi đủ', () => {
    const load = vi.fn(({ page }: { page: number; size: number }) =>
      of(pageOf(names(page === 2 ? 50 : 200, page * 200), 450)),
    );
    const rows = make(load);
    rows.load();
    expect(rows.items()).toEqual(names(450));
    expect(load.mock.calls.map(([query]) => query.page)).toEqual([0, 1, 2]);
    expect(rows.loading()).toBe(false);
  });

  it('dừng ở 2.000 dòng và cho biết còn nữa', () => {
    const rows = make(() => of(pageOf(names(200), 5_000)));
    rows.load();
    expect(rows.items()).toHaveLength(2_000);
    expect(rows.total()).toBe(5_000);
  });

  it('tải lại lỗi thì giữ các dòng cũ và báo lỗi', () => {
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    let fail = false;
    const rows = make(() => (fail ? throwError(() => new Error('hỏng')) : of(pageOf(['a'], 1))));
    rows.load();
    fail = true;
    rows.load();
    expect(rows.items()).toEqual(['a']);
    expect(rows.error()).not.toBeNull();
    fail = false;
    rows.load();
    expect(rows.error()).toBeNull();
  });

  it('change feed: chỉ tải lại khi màn hình đã tải; lần tải sau bỏ lần đang chạy', () => {
    vi.useFakeTimers();
    const first = new Subject<PageResult<string>>();
    let count = 0;
    const rows = make(() => (++count === 1 ? first.asObservable() : of(pageOf(['mới'], 1))));
    changed();
    vi.advanceTimersByTime(1_000);
    expect(count).toBe(0);
    rows.load();
    changed();
    changed();
    vi.advanceTimersByTime(1_000);
    expect(count).toBe(2);
    first.next(pageOf(['cũ'], 1));
    expect(rows.items()).toEqual(['mới']);
  });
});
