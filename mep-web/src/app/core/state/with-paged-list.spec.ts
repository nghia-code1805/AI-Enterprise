import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { inject } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { API_BASE_URL } from '@api/api-base-url';
import { ApiClient, OperationData } from '@api/api-client';
import { signalStore } from '@ngrx/signals';
import { Observable, Subject } from 'rxjs';
import { ApiError, ErrorCodes } from '../errors/api-error';
import { UpdatesListener, UpdatesService } from '../updates/updates.service';
import { ListQuery, PageResult, toListParams } from './paging';
import { withPagedList } from './with-paged-list';

const BASE = 'http://localhost:8180';

interface Thing {
  id: string;
  name: string;
}

interface ThingFilter {
  q?: string | null;
  status?: string;
}

interface ThingsData extends OperationData {
  url: '/api/things';
  query?: Record<string, unknown>;
}

interface ThingsResponses {
  200: PageResult<Thing>;
}

function pageOf(items: Thing[], page = 0, size = 20, totalItems = items.length): PageResult<Thing> {
  return { items, page, size, totalItems, totalPages: Math.max(1, Math.ceil(totalItems / size)) };
}

function thing(n: number): Thing {
  return { id: `id-${String(n)}`, name: `Thing ${String(n)}` };
}

function problem(status: number, code: string): { body: object; init: { status: number; statusText: string } } {
  return {
    body: {
      type: `urn:mep:problem:${code}`,
      title: 'Tiêu đề',
      status,
      detail: 'Chi tiết tiếng Việt',
      instance: '/api/things',
      code,
      traceId: 'a'.repeat(32),
      errors: [],
    },
    init: { status, statusText: 'x' },
  };
}

/** Bản giả của `UpdatesService`: ghi lại listener của từng topic và các lần hủy đăng ký. */
class FakeUpdates {
  readonly listeners = new Map<string, UpdatesListener>();
  readonly unwatched: string[] = [];
  readonly watch = vi.fn((topic: string, listener: UpdatesListener): (() => void) => {
    this.listeners.set(topic, listener);
    return () => {
      this.unwatched.push(topic);
    };
  });
}

describe('withPagedList', () => {
  /** Hàm tải do từng test đặt; mặc định gọi API thật qua ApiClient để kiểm tham số query. */
  let loader: ((query: ListQuery<ThingFilter>) => Observable<PageResult<Thing>>) | null;
  let topic: string | undefined;
  let extra: { defaultSize?: number; defaultSort?: string };
  let updates: FakeUpdates;
  let http: HttpTestingController;
  let setupInjected: boolean;

  const ThingStore = signalStore(
    withPagedList<Thing, ThingFilter>(() => {
      const api = inject(ApiClient);
      setupInjected = true;
      return {
        ...extra,
        ...(topic === undefined ? {} : { topic }),
        load: (query) =>
          loader === null
            ? api.get<ThingsData, ThingsResponses>({ url: '/api/things', query: toListParams(query) })
            : loader(query),
      };
    }),
  );

  type Store = InstanceType<typeof ThingStore>;

  function create(): Store {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: API_BASE_URL, useValue: BASE },
        { provide: UpdatesService, useValue: updates },
        ThingStore,
      ],
    });
    http = TestBed.inject(HttpTestingController);
    return TestBed.inject(ThingStore);
  }

  /** Request GET /api/things đang chờ, kèm khóa query đã sắp để so sánh. */
  function expectThings(): { req: ReturnType<HttpTestingController['expectOne']>; keys: string[] } {
    const req = http.expectOne((r) => r.url === `${BASE}/api/things`);
    return { req, keys: [...req.request.params.keys()].sort() };
  }

  beforeEach(() => {
    loader = null;
    topic = undefined;
    extra = {};
    updates = new FakeUpdates();
    setupInjected = false;
  });

  afterEach(() => {
    vi.useRealTimers();
    http.verify();
  });

  describe('trạng thái ban đầu và cấu hình', () => {
    it('chưa tải: không có dòng, trang 0, kích thước 20, không thứ tự, không bộ lọc, không đang tải, không lỗi', () => {
      const store = create();
      expect(store.items()).toEqual([]);
      expect(store.page()).toBe(0);
      expect(store.size()).toBe(20);
      expect(store.sort()).toBeNull();
      expect(store.filter()).toEqual({});
      expect(store.totalItems()).toBe(0);
      expect(store.totalPages()).toBe(0);
      expect(store.loading()).toBe(false);
      expect(store.error()).toBeNull();
    });

    it('setup chạy trong ngữ cảnh inject (gọi được inject)', () => {
      create();
      expect(setupInjected).toBe(true);
    });

    it('defaultSize và defaultSort của cấu hình là trạng thái đầu và đi vào request đầu tiên', () => {
      extra = { defaultSize: 50, defaultSort: 'name,desc' };
      const store = create();
      expect(store.size()).toBe(50);
      expect(store.sort()).toBe('name,desc');
      store.load();
      const { req } = expectThings();
      expect(req.request.params.get('size')).toBe('50');
      expect(req.request.params.get('sort')).toBe('name,desc');
      req.flush(pageOf([]));
    });

    it('defaultSize ngoài 1–200 làm kho không dựng được (lỗi cấu hình, không im lặng kẹp)', () => {
      extra = { defaultSize: 201 };
      expect(() => create()).toThrow(RangeError);
    });

    it('defaultSort sai dạng làm kho không dựng được', () => {
      extra = { defaultSort: 'name;x' };
      expect(() => create()).toThrow(RangeError);
    });
  });

  describe('truy vấn', () => {
    it('load(): chỉ gửi page và size khi chưa có sort và bộ lọc', () => {
      const store = create();
      store.load();
      const { req, keys } = expectThings();
      expect(keys).toEqual(['page', 'size']);
      expect(req.request.params.get('page')).toBe('0');
      expect(req.request.params.get('size')).toBe('20');
      req.flush(pageOf([]));
    });

    it('trang, kích thước, sort và bộ lọc đi vào query đúng tên; trường lọc undefined bị bỏ', () => {
      const store = create();
      store.setSort('name,desc');
      expectThings().req.flush(pageOf([]));
      store.setFilter({ q: 'abc', status: undefined });
      expectThings().req.flush(pageOf([]));
      store.setPage(3, 50);
      const { req, keys } = expectThings();
      expect(keys).toEqual(['page', 'q', 'size', 'sort']);
      expect(req.request.params.get('page')).toBe('3');
      expect(req.request.params.get('size')).toBe('50');
      expect(req.request.params.get('sort')).toBe('name,desc');
      expect(req.request.params.get('q')).toBe('abc');
      req.flush(pageOf([]));
    });

    it('setFilter({ q: null }) không gửi q', () => {
      const store = create();
      store.setFilter({ q: null });
      const { req, keys } = expectThings();
      expect(keys).toEqual(['page', 'size']);
      req.flush(pageOf([]));
    });

    it('thành công: dòng, tổng số, tổng trang vào state và loading về false', () => {
      const store = create();
      store.load();
      expect(store.loading()).toBe(true);
      expectThings().req.flush(pageOf([thing(1), thing(2)], 0, 20, 45));
      expect(store.items()).toEqual([thing(1), thing(2)]);
      expect(store.totalItems()).toBe(45);
      expect(store.totalPages()).toBe(3);
      expect(store.loading()).toBe(false);
      expect(store.error()).toBeNull();
    });

    it('load(partial) áp một phần truy vấn rồi tải', () => {
      const store = create();
      store.load({ page: 2, size: 10, sort: 'name,asc', filter: { q: 'x' } });
      const { req } = expectThings();
      expect(req.request.params.get('page')).toBe('2');
      expect(req.request.params.get('size')).toBe('10');
      expect(req.request.params.get('sort')).toBe('name,asc');
      expect(req.request.params.get('q')).toBe('x');
      req.flush(pageOf([]));
      expect(store.page()).toBe(2);
      expect(store.size()).toBe(10);
    });

    it('load(partial) sai kích thước ném và không gửi request', () => {
      const store = create();
      expect(() => store.load({ size: 500 })).toThrow(RangeError);
      http.expectNone(`${BASE}/api/things`);
    });
  });

  describe('đổi trang, thứ tự, bộ lọc', () => {
    it.each([
      [0, 0],
      [0, 201],
      [-1, 20],
      [1.5, 20],
    ])('setPage(%s, %s) ném lỗi, không đổi state và không gửi request', (page, size) => {
      const store = create();
      expect(() => store.setPage(page, size)).toThrow(RangeError);
      expect(store.page()).toBe(0);
      expect(store.size()).toBe(20);
      http.expectNone(`${BASE}/api/things`);
    });

    it('setPage(0, 200) và setPage(0, 1) hợp lệ', () => {
      const store = create();
      store.setPage(0, 200);
      expectThings().req.flush(pageOf([]));
      store.setPage(0, 1);
      expectThings().req.flush(pageOf([]));
      expect(store.size()).toBe(1);
    });

    it('setSort sai dạng ném lỗi và không gửi request', () => {
      const store = create();
      expect(() => store.setSort('name,up')).toThrow(RangeError);
      http.expectNone(`${BASE}/api/things`);
    });

    it('setSort(null) bỏ thứ tự; setSort đưa về trang 0', () => {
      const store = create();
      store.setPage(4, 20);
      expectThings().req.flush(pageOf([]));
      store.setSort('name,asc');
      expect(store.page()).toBe(0);
      expectThings().req.flush(pageOf([]));
      store.setSort(null);
      const { req, keys } = expectThings();
      expect(keys).toEqual(['page', 'size']);
      expect(store.sort()).toBeNull();
      req.flush(pageOf([]));
    });

    it('setFilter đưa về trang 0 và tải lại', () => {
      const store = create();
      store.setPage(4, 20);
      expectThings().req.flush(pageOf([]));
      store.setFilter({ status: 'OPEN' });
      expect(store.page()).toBe(0);
      expect(store.filter()).toEqual({ status: 'OPEN' });
      const { req } = expectThings();
      expect(req.request.params.get('page')).toBe('0');
      expect(req.request.params.get('status')).toBe('OPEN');
      req.flush(pageOf([]));
    });

    it('reload chạy lại đúng truy vấn hiện tại (trang, kích thước, sort, lọc)', () => {
      const store = create();
      store.load({ page: 2, size: 50, sort: 'name,desc', filter: { q: 'abc' } });
      expectThings().req.flush(pageOf([thing(1)]));
      store.reload();
      const { req } = expectThings();
      expect(req.request.params.get('page')).toBe('2');
      expect(req.request.params.get('size')).toBe('50');
      expect(req.request.params.get('sort')).toBe('name,desc');
      expect(req.request.params.get('q')).toBe('abc');
      req.flush(pageOf([thing(2)]));
      expect(store.items()).toEqual([thing(2)]);
    });
  });

  describe('request mới hủy request cũ', () => {
    it('HttpClient: request thứ nhất bị hủy khi có request thứ hai', () => {
      const store = create();
      store.setPage(0, 20);
      const first = http.expectOne(`${BASE}/api/things?page=0&size=20`);
      store.setPage(1, 20);
      expect(first.cancelled).toBe(true);
      const second = http.expectOne(`${BASE}/api/things?page=1&size=20`);
      second.flush(pageOf([thing(21)], 1, 20, 40));
      expect(store.items()).toEqual([thing(21)]);
      expect(store.loading()).toBe(false);
    });

    it('phản hồi cũ đến sau không đè kết quả mới (kể cả khi nguồn cũ vẫn phát)', () => {
      const sources = new Map<number, Subject<PageResult<Thing>>>();
      loader = (query) => {
        const subject = new Subject<PageResult<Thing>>();
        sources.set(query.page, subject);
        return subject;
      };
      const store = create();
      store.setPage(0, 20);
      store.setPage(1, 20);
      sources.get(1)?.next(pageOf([thing(21)], 1));
      sources.get(1)?.complete();
      // Nguồn của trang 0 đã bị hủy đăng ký: phát thêm cũng không tới store.
      sources.get(0)?.next(pageOf([thing(1)], 0));
      expect(store.items()).toEqual([thing(21)]);
      expect(store.loading()).toBe(false);
    });

    it('lỗi của request cũ bị hủy không lộ ra cho request mới', () => {
      const sources = new Map<number, Subject<PageResult<Thing>>>();
      loader = (query) => {
        const subject = new Subject<PageResult<Thing>>();
        sources.set(query.page, subject);
        return subject;
      };
      const store = create();
      store.setPage(0, 20);
      store.setPage(1, 20);
      sources.get(0)?.error(new Error('cũ'));
      expect(store.error()).toBeNull();
      expect(store.loading()).toBe(true);
      sources.get(1)?.next(pageOf([thing(21)], 1));
      expect(store.items()).toEqual([thing(21)]);
    });
  });

  describe('trạng thái đang tải và lỗi', () => {
    it('loading: true từ lúc gửi tới lúc có kết quả', () => {
      const store = create();
      const seen: boolean[] = [];
      expect(store.loading()).toBe(false);
      store.load();
      seen.push(store.loading());
      expectThings().req.flush(pageOf([]));
      seen.push(store.loading());
      expect(seen).toEqual([true, false]);
    });

    it('lỗi API: error là ApiError theo problem+json, loading về false, dòng của trang tốt gần nhất được giữ', () => {
      const store = create();
      store.load();
      expectThings().req.flush(pageOf([thing(1), thing(2)], 0, 20, 2));
      store.setPage(1, 20);
      const failure = problem(503, 'MEP-API-BUSY');
      expectThings().req.flush(failure.body, failure.init);
      const error = store.error();
      expect(error).toBeInstanceOf(ApiError);
      expect(error?.code).toBe('MEP-API-BUSY');
      expect(error?.status).toBe(503);
      expect(error?.traceId).toBe('a'.repeat(32));
      expect(store.loading()).toBe(false);
      expect(store.items()).toEqual([thing(1), thing(2)]);
      expect(store.totalItems()).toBe(2);
    });

    it('lỗi mạng: ApiError MEP-WEB-NETWORK', () => {
      const store = create();
      store.load();
      expectThings().req.error(new ProgressEvent('error'));
      expect(store.error()?.code).toBe(ErrorCodes.NETWORK);
    });

    it('lỗi không phải ApiError (ngoại lệ lập trình) thành MEP-WEB-UNEXPECTED, không lộ thông điệp gốc', () => {
      const log = vi.spyOn(console, 'error').mockImplementation(() => undefined);
      loader = () => {
        throw new Error('bí mật nội bộ');
      };
      const store = create();
      store.load();
      expect(store.error()?.code).toBe(ErrorCodes.UNEXPECTED);
      expect(store.error()?.message).not.toContain('bí mật');
      expect(store.loading()).toBe(false);
      expect(log).toHaveBeenCalled();
      log.mockRestore();
    });

    it('một ngoại lệ đồng bộ của load không làm chết kho: lần tải sau vẫn chạy', () => {
      const log = vi.spyOn(console, 'error').mockImplementation(() => undefined);
      loader = () => {
        throw new Error('lần một');
      };
      const store = create();
      store.load();
      loader = null;
      store.reload();
      expectThings().req.flush(pageOf([thing(1)]));
      expect(store.items()).toEqual([thing(1)]);
      expect(store.error()).toBeNull();
      log.mockRestore();
    });

    it('lần tải sau thành công xóa lỗi', () => {
      const store = create();
      store.load();
      const failure = problem(500, 'MEP-API-INTERNAL');
      expectThings().req.flush(failure.body, failure.init);
      expect(store.error()).not.toBeNull();
      store.reload();
      expect(store.error()).toBeNull();
      expectThings().req.flush(pageOf([thing(1)]));
      expect(store.error()).toBeNull();
    });
  });

  describe('tải lại theo change feed', () => {
    it('không có topic thì không đăng ký nghe', () => {
      create();
      expect(updates.watch).not.toHaveBeenCalled();
    });

    it('có topic thì đăng ký nghe đúng topic đó', () => {
      topic = 'sales.orders';
      create();
      expect(updates.watch).toHaveBeenCalledTimes(1);
      expect(updates.watch.mock.calls[0]?.[0]).toBe('sales.orders');
    });

    function started(): Store {
      topic = 'things';
      const store = create();
      store.load();
      expectThings().req.flush(pageOf([thing(1)]));
      return store;
    }

    it('ba sự kiện trong 300 ms gộp thành một lần tải lại, sau khi hết im lặng 300 ms', () => {
      vi.useFakeTimers();
      started();
      const listener = updates.listeners.get('things');
      listener?.changed(['id-1']);
      vi.advanceTimersByTime(100);
      listener?.changed(['id-2']);
      vi.advanceTimersByTime(100);
      listener?.changed(['id-3']);
      vi.advanceTimersByTime(299);
      http.expectNone(`${BASE}/api/things`);
      vi.advanceTimersByTime(1);
      const { req } = expectThings();
      req.flush(pageOf([thing(9)]));
      vi.advanceTimersByTime(5000);
      http.expectNone(`${BASE}/api/things`);
    });

    it('tải lại giữ nguyên truy vấn hiện tại', () => {
      vi.useFakeTimers();
      const store = started();
      store.setPage(2, 50);
      expectThings().req.flush(pageOf([thing(1)], 2, 50, 120));
      updates.listeners.get('things')?.changed(['id-1']);
      vi.advanceTimersByTime(300);
      const { req } = expectThings();
      expect(req.request.params.get('page')).toBe('2');
      expect(req.request.params.get('size')).toBe('50');
      req.flush(pageOf([thing(1)], 2, 50, 120));
    });

    it('reset cũng tải lại, gộp trong 300 ms', () => {
      vi.useFakeTimers();
      started();
      updates.listeners.get('things')?.reset();
      vi.advanceTimersByTime(299);
      http.expectNone(`${BASE}/api/things`);
      vi.advanceTimersByTime(1);
      expectThings().req.flush(pageOf([]));
    });

    it('chưa từng tải thì sự kiện không kéo theo request', () => {
      vi.useFakeTimers();
      topic = 'things';
      create();
      updates.listeners.get('things')?.changed(['id-1']);
      vi.advanceTimersByTime(1000);
      http.expectNone(`${BASE}/api/things`);
    });

    it('tải lại do change feed lỗi thì chỉ đặt error, giữ dòng cũ', () => {
      vi.useFakeTimers();
      const store = started();
      updates.listeners.get('things')?.changed(['id-1']);
      vi.advanceTimersByTime(300);
      const failure = problem(503, 'MEP-API-BUSY');
      expectThings().req.flush(failure.body, failure.init);
      expect(store.error()?.code).toBe('MEP-API-BUSY');
      expect(store.items()).toEqual([thing(1)]);
    });

    it('hủy đăng ký khi kho bị hủy và không còn tải lại theo hẹn giờ đang chờ', () => {
      vi.useFakeTimers();
      started();
      updates.listeners.get('things')?.changed(['id-1']);
      TestBed.resetTestingModule();
      expect(updates.unwatched).toEqual(['things']);
      vi.advanceTimersByTime(1000);
      http.expectNone(`${BASE}/api/things`);
    });

    it('kho không có topic bị hủy thì không có gì để hủy đăng ký', () => {
      create();
      TestBed.resetTestingModule();
      expect(updates.unwatched).toEqual([]);
    });
  });
});
