import { HttpClient, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { inject } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { signalStore } from '@ngrx/signals';
import { map, Observable, of, Subject } from 'rxjs';
import { DocumentStatus } from '@shared/document';
import { Notifier } from '@shared/notify/notifier';
import { ApiError } from '../errors/api-error';
import { CommandPendingError, IDEMPOTENCY_KEY_PATTERN } from '../http/idempotency';
import { UpdatesListener, UpdatesService } from '../updates/updates.service';
import { DocumentResult, DocumentTransition, NothingToRetryError, withDocument } from './with-document';

const BASE = 'http://localhost:8180';

interface Voucher {
  id: string;
  status: DocumentStatus;
  note: string;
}

interface VoucherChanges {
  note: string;
}

function voucher(status: DocumentStatus = 'DRAFT', id = 'v1', note = 'ghi chú'): Voucher {
  return { id, status, note };
}

function result(body: Voucher, version: number): DocumentResult<Voucher> {
  return { body, etag: `"${String(version)}"` };
}

function apiError(status: number, code: string): ApiError {
  return new ApiError({ status, code, title: 'Tiêu đề', detail: 'Chi tiết', traceId: 'b'.repeat(32) });
}

function problem(status: number, code: string): { body: object; init: { status: number; statusText: string } } {
  return {
    body: {
      type: `urn:mep:problem:${code}`,
      title: 'Tiêu đề',
      status,
      detail: 'Chi tiết tiếng Việt',
      instance: '/api/vouchers/v1',
      code,
      traceId: 'a'.repeat(32),
      errors: [],
    },
    init: { status, statusText: 'x' },
  };
}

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

interface TransitionCall {
  id: string;
  action: DocumentTransition;
  ifMatch: string | null;
  key: string;
}

describe('withDocument', () => {
  let topic: string | undefined;
  let updates: FakeUpdates;
  let http: HttpTestingController;
  let notifier: {
    error: ReturnType<typeof vi.fn>;
    info: ReturnType<typeof vi.fn>;
    confirmConflict: ReturnType<typeof vi.fn>;
  };
  /** Thay thế việc tải/ghi/chuyển trạng thái bằng nguồn do test điều khiển; `null` thì dùng HttpClient thật. */
  let loadFn: ((id: string) => Observable<DocumentResult<Voucher>>) | null;
  let saveFn: ((id: string, changes: VoucherChanges, ifMatch: string) => Observable<DocumentResult<Voucher>>) | null;
  let transitionFn: (call: TransitionCall) => Observable<DocumentResult<Voucher>>;
  let transitionCalls: TransitionCall[];
  let loadCalls: string[];

  const VoucherStore = signalStore(
    withDocument<Voucher, VoucherChanges>(() => {
      const client = inject(HttpClient);
      return {
        ...(topic === undefined ? {} : { topic }),
        commandOptions: { inProgressDelayMs: 0 },
        load: (id) => {
          loadCalls.push(id);
          return loadFn !== null
            ? loadFn(id)
            : client
                .get<Voucher>(`${BASE}/api/vouchers/${id}`, { observe: 'response' })
                .pipe(
                  map((response) => ({ body: response.body as Voucher, etag: response.headers.get('ETag') ?? '' })),
                );
        },
        save: (id, changes, ifMatch) =>
          saveFn !== null
            ? saveFn(id, changes, ifMatch)
            : client
                .put<Voucher>(`${BASE}/api/vouchers/${id}`, changes, {
                  headers: { 'If-Match': ifMatch },
                  observe: 'response',
                })
                .pipe(
                  map((response) => ({ body: response.body as Voucher, etag: response.headers.get('ETag') ?? '' })),
                ),
        transition: (id, action, ifMatch, key) => {
          const call = { id, action, ifMatch, key };
          transitionCalls.push(call);
          return transitionFn(call);
        },
      };
    }),
  );

  type Store = InstanceType<typeof VoucherStore>;

  function create(): Store {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: Notifier, useValue: notifier },
        { provide: UpdatesService, useValue: updates },
        VoucherStore,
      ],
    });
    http = TestBed.inject(HttpTestingController);
    return TestBed.inject(VoucherStore);
  }

  /** Mở chứng từ `v1` bằng HttpClient, ETag `"3"`. */
  function open(store: Store, status: DocumentStatus = 'DRAFT'): void {
    store.load('v1');
    http.expectOne(`${BASE}/api/vouchers/v1`).flush(voucher(status), { headers: { ETag: '"3"' } });
  }

  /** Mở chứng từ bằng nguồn do test điều khiển (loadFn). */
  function openWith(store: Store, status: DocumentStatus = 'DRAFT', version = 3): void {
    loadFn = () => of(result(voucher(status), version));
    store.load('v1');
  }

  beforeEach(() => {
    topic = undefined;
    updates = new FakeUpdates();
    notifier = {
      error: vi.fn(),
      info: vi.fn(),
      confirmConflict: vi.fn(() => of('reload' as const)),
    };
    loadFn = null;
    saveFn = null;
    transitionFn = () => new Subject<DocumentResult<Voucher>>();
    transitionCalls = [];
    loadCalls = [];
  });

  afterEach(() => {
    vi.useRealTimers();
    http.verify();
  });

  describe('trạng thái ban đầu', () => {
    it('chưa mở chứng từ nào: không doc, không etag, không bận, không lỗi, không xung đột', () => {
      const store = create();
      expect(store.doc()).toBeNull();
      expect(store.etag()).toBeNull();
      expect(store.loading()).toBe(false);
      expect(store.saving()).toBe(false);
      expect(store.transitioning()).toBe(false);
      expect(store.error()).toBeNull();
      expect(store.conflict()).toBe(false);
      expect(store.canEdit()).toBe(false);
      expect(store.isPosted()).toBe(false);
      expect(store.canSave()).toBe(false);
      expect(store.canTransition()).toBe(false);
    });
  });

  describe('load', () => {
    it('lưu doc và etag nguyên chuỗi (kể cả dấu nháy)', () => {
      const store = create();
      store.load('v1');
      expect(store.loading()).toBe(true);
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(voucher(), { headers: { ETag: '"3"' } });
      expect(store.doc()).toEqual(voucher());
      expect(store.etag()).toBe('"3"');
      expect(store.loading()).toBe(false);
      expect(store.error()).toBeNull();
    });

    it('lỗi khi người dùng mở: đặt error và hiện thông báo; 404 thì không có nút tải lại', () => {
      const store = create();
      store.load('v1');
      const failure = problem(404, 'MEP-API-NOT-FOUND');
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(failure.body, failure.init);
      expect(store.error()?.code).toBe('MEP-API-NOT-FOUND');
      expect(store.loading()).toBe(false);
      expect(store.doc()).toBeNull();
      expect(notifier.error).toHaveBeenCalledTimes(1);
    });

    it('chuyển sang chứng từ khác: xóa doc cũ ngay, hủy lần tải của chứng từ trước, phản hồi cũ không đè', () => {
      const sources = new Map<string, Subject<DocumentResult<Voucher>>>();
      loadFn = (id) => {
        const subject = new Subject<DocumentResult<Voucher>>();
        sources.set(id, subject);
        return subject;
      };
      const store = create();
      store.load('v1');
      sources.get('v1')?.next(result(voucher('DRAFT', 'v1'), 1));
      expect(store.doc()?.id).toBe('v1');
      store.load('v2');
      expect(store.doc()).toBeNull();
      expect(store.etag()).toBeNull();
      store.load('v3');
      sources.get('v2')?.next(result(voucher('DRAFT', 'v2'), 5));
      expect(store.doc()).toBeNull();
      sources.get('v3')?.next(result(voucher('DRAFT', 'v3'), 7));
      expect(store.doc()?.id).toBe('v3');
      expect(store.etag()).toBe('"7"');
      sources.get('v1')?.next(result(voucher('DRAFT', 'v1'), 9));
      expect(store.doc()?.id).toBe('v3');
    });

    it('load lại đúng chứng từ đang mở không xóa doc trong lúc tải', () => {
      const store = create();
      open(store);
      store.load('v1');
      expect(store.doc()).toEqual(voucher());
      expect(store.loading()).toBe(true);
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(voucher('DRAFT', 'v1', 'mới'), { headers: { ETag: '"4"' } });
      expect(store.doc()?.note).toBe('mới');
      expect(store.etag()).toBe('"4"');
    });

    it('canEdit chỉ đúng với DRAFT; isPosted chỉ đúng với POSTED', () => {
      const flags: Record<DocumentStatus, [boolean, boolean]> = {
        DRAFT: [true, false],
        PENDING_APPROVAL: [false, false],
        APPROVED: [false, false],
        POSTED: [false, true],
      };
      for (const [status, [canEdit, isPosted]] of Object.entries(flags) as [DocumentStatus, [boolean, boolean]][]) {
        TestBed.resetTestingModule();
        const store = create();
        openWith(store, status);
        expect(store.canEdit()).toBe(canEdit);
        expect(store.isPosted()).toBe(isPosted);
      }
    });
  });

  describe('save và xung đột', () => {
    it('gửi If-Match đúng ETag đã lưu (có dấu nháy), cập nhật doc và etag từ phản hồi, saving true rồi false', () => {
      const store = create();
      open(store);
      store.save({ note: 'sửa' });
      expect(store.saving()).toBe(true);
      const req = http.expectOne(`${BASE}/api/vouchers/v1`);
      expect(req.request.method).toBe('PUT');
      expect(req.request.headers.get('If-Match')).toBe('"3"');
      expect(req.request.body).toEqual({ note: 'sửa' });
      req.flush(voucher('DRAFT', 'v1', 'sửa'), { headers: { ETag: '"4"' } });
      expect(store.saving()).toBe(false);
      expect(store.doc()?.note).toBe('sửa');
      expect(store.etag()).toBe('"4"');
      expect(store.error()).toBeNull();
      store.save({ note: 'sửa tiếp' });
      expect(http.expectOne(`${BASE}/api/vouchers/v1`).request.headers.get('If-Match')).toBe('"4"');
    });

    it('save khi chưa mở chứng từ là lỗi lập trình', () => {
      const store = create();
      expect(() => store.save({ note: 'x' })).toThrow(Error);
    });

    it('save khi đang lưu ném CommandPendingError (chặn bấm đúp)', () => {
      const store = create();
      open(store);
      store.save({ note: 'a' });
      expect(() => store.save({ note: 'b' })).toThrow(CommandPendingError);
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(voucher(), { headers: { ETag: '"4"' } });
    });

    it('409 MEP-API-CONFLICT: conflict true, hộp thoại xung đột; chọn tải lại thì tải lại và xóa conflict', () => {
      const store = create();
      open(store);
      store.save({ note: 'sửa' });
      const failure = problem(409, 'MEP-API-CONFLICT');
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(failure.body, failure.init);
      expect(notifier.confirmConflict).toHaveBeenCalledTimes(1);
      expect(store.saving()).toBe(false);
      // Hộp thoại giả trả 'reload' ngay: đã có request tải lại.
      http
        .expectOne(`${BASE}/api/vouchers/v1`)
        .flush(voucher('DRAFT', 'v1', 'của người khác'), { headers: { ETag: '"5"' } });
      expect(store.conflict()).toBe(false);
      expect(store.error()).toBeNull();
      expect(store.doc()?.note).toBe('của người khác');
      expect(store.etag()).toBe('"5"');
    });

    it('409 MEP-API-CONFLICT, người dùng chọn hủy: không tải lại, conflict và error giữ nguyên, canSave sai', () => {
      notifier.confirmConflict = vi.fn(() => of('cancel' as const));
      const store = create();
      open(store);
      store.save({ note: 'sửa' });
      const failure = problem(409, 'MEP-API-CONFLICT');
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(failure.body, failure.init);
      http.expectNone(`${BASE}/api/vouchers/v1`);
      expect(store.conflict()).toBe(true);
      expect(store.error()?.code).toBe('MEP-API-CONFLICT');
      expect(store.doc()?.note).toBe('ghi chú');
      expect(store.etag()).toBe('"3"');
      expect(store.canSave()).toBe(false);
      expect(store.canTransition()).toBe(false);
    });

    it('reload() tường minh sau xung đột cũng xóa conflict', () => {
      notifier.confirmConflict = vi.fn(() => of('cancel' as const));
      const store = create();
      open(store);
      store.save({ note: 'sửa' });
      const failure = problem(409, 'MEP-API-CONFLICT');
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(failure.body, failure.init);
      store.reload();
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(voucher(), { headers: { ETag: '"6"' } });
      expect(store.conflict()).toBe(false);
      expect(store.canSave()).toBe(true);
    });

    it('428 và lỗi khác: đặt error, không đặt conflict, hiện thông báo', () => {
      const store = create();
      open(store);
      store.save({ note: 'sửa' });
      const failure = problem(428, 'MEP-API-PRECONDITION-REQUIRED');
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(failure.body, failure.init);
      expect(store.error()?.code).toBe('MEP-API-PRECONDITION-REQUIRED');
      expect(store.conflict()).toBe(false);
      expect(store.saving()).toBe(false);
      expect(notifier.error).toHaveBeenCalledTimes(1);
      expect(notifier.confirmConflict).not.toHaveBeenCalled();
    });

    it('lỗi tạm thời khi lưu: thông báo có nút Thử lại, bấm thì gửi lại cùng thay đổi và ETag', () => {
      const store = create();
      open(store);
      store.save({ note: 'sửa' });
      const failure = problem(503, 'MEP-API-BUSY');
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(failure.body, failure.init);
      const notice = notifier.error.mock.calls[0]?.[0] as { actions?: { label: string; run: () => void }[] };
      expect(notice.actions?.map((a) => a.label)).toEqual(['Thử lại']);
      notice.actions?.[0]?.run();
      const req = http.expectOne(`${BASE}/api/vouchers/v1`);
      expect(req.request.headers.get('If-Match')).toBe('"3"');
      expect(req.request.body).toEqual({ note: 'sửa' });
      req.flush(voucher('DRAFT', 'v1', 'sửa'), { headers: { ETag: '"4"' } });
      expect(store.etag()).toBe('"4"');
    });

    it('tải ngầm: cùng phiên bản thì giữ lý do lõi vừa từ chối, bản đã đổi thì xóa', () => {
      topic = 'vouchers';
      const store = create();
      open(store);
      store.save({ note: 'sửa' });
      const failure = problem(422, 'MEP-API-VALIDATION');
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(failure.body, failure.init);
      updates.listeners.get('vouchers')?.changed(['v1']);
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(voucher(), { headers: { ETag: '"3"' } });
      expect(store.error()?.code).toBe('MEP-API-VALIDATION');
      updates.listeners.get('vouchers')?.changed(['v1']);
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(voucher(), { headers: { ETag: '"4"' } });
      expect(store.error()).toBeNull();
    });

    it('lỗi của lần tải trước hết khi tải ngầm được, dù phiên bản không đổi', () => {
      topic = 'vouchers';
      const store = create();
      open(store);
      const failure = problem(503, 'MEP-API-BUSY');
      updates.listeners.get('vouchers')?.changed(['v1']);
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(failure.body, failure.init);
      expect(store.error()?.code).toBe('MEP-API-BUSY');
      updates.listeners.get('vouchers')?.changed(['v1']);
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(voucher(), { headers: { ETag: '"3"' } });
      expect(store.error()).toBeNull();
    });

    it('Thử lại giữ If-Match của lần bấm dù kho đã nhận ETag mới giữa chừng; lệch thì 409 và không ghi đè', () => {
      topic = 'vouchers';
      notifier.confirmConflict = vi.fn(() => of('cancel' as const));
      const store = create();
      open(store);
      store.save({ note: 'của A' });
      const failure = problem(503, 'MEP-API-BUSY');
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(failure.body, failure.init);
      const notice = notifier.error.mock.calls[0]?.[0] as { actions?: { label: string; run: () => void }[] };

      // Người khác lưu (ETag "4"); tải ngầm của change feed mang bản đó về kho.
      updates.listeners.get('vouchers')?.changed(['v1']);
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(voucher('DRAFT', 'v1', 'của B'), { headers: { ETag: '"4"' } });
      expect(store.etag()).toBe('"4"');

      notice.actions?.[0]?.run();
      const retry = http.expectOne(`${BASE}/api/vouchers/v1`);
      expect(retry.request.method).toBe('PUT');
      expect(retry.request.headers.get('If-Match')).toBe('"3"');
      const conflict = problem(409, 'MEP-API-CONFLICT');
      retry.flush(conflict.body, conflict.init);
      expect(store.conflict()).toBe(true);
      expect(store.doc()?.note).toBe('của B');
      expect(store.etag()).toBe('"4"');
    });

    it('đang lưu: load(cùng id) và reload() không gửi GET; xong thì ETag là của phản hồi ghi', () => {
      const saves = new Subject<DocumentResult<Voucher>>();
      saveFn = () => saves;
      const store = create();
      openWith(store);
      loadCalls.length = 0;
      store.save({ note: 'x' });
      store.load('v1');
      store.reload();
      expect(loadCalls).toEqual([]);
      saves.next(result(voucher('DRAFT', 'v1', 'x'), 4));
      expect(store.etag()).toBe('"4"');
      expect(loadCalls).toEqual([]);
    });

    it('đang lưu: kích hoạt nút của toast lỗi tải cũ không gửi GET (kết quả cũ không đè ETag mới)', () => {
      const saves = new Subject<DocumentResult<Voucher>>();
      const store = create();
      openWith(store);
      loadFn = () => {
        throw apiError(503, 'MEP-API-BUSY');
      };
      store.reload();
      const notice = notifier.error.mock.calls[0]?.[0] as { actions?: { label: string; run: () => void }[] };
      expect(notice.actions?.length).toBeGreaterThan(0);
      loadCalls.length = 0;
      saveFn = () => saves;
      store.save({ note: 'x' });
      for (const action of notice.actions ?? []) {
        action.run();
      }
      expect(loadCalls).toEqual([]);
      saves.next(result(voucher('DRAFT', 'v1', 'x'), 4));
      expect(store.etag()).toBe('"4"');
      expect(loadCalls).toEqual([]);
    });

    it('đang chuyển trạng thái: load(cùng id) và reload() không gửi GET', () => {
      const store = create();
      openWith(store);
      loadCalls.length = 0;
      store.transition('submit');
      store.load('v1');
      store.reload();
      expect(loadCalls).toEqual([]);
    });

    it('lưu thành công xóa xung đột và lỗi cũ', () => {
      notifier.confirmConflict = vi.fn(() => of('cancel' as const));
      const store = create();
      open(store);
      store.save({ note: 'a' });
      const failure = problem(409, 'MEP-API-CONFLICT');
      http.expectOne(`${BASE}/api/vouchers/v1`).flush(failure.body, failure.init);
      saveFn = () => of(result(voucher('DRAFT', 'v1', 'b'), 8));
      store.save({ note: 'b' });
      expect(store.conflict()).toBe(false);
      expect(store.error()).toBeNull();
      expect(store.etag()).toBe('"8"');
    });

    it('phản hồi lưu của chứng từ đã bị bỏ để mở chứng từ khác không đè doc mới', () => {
      const saves = new Subject<DocumentResult<Voucher>>();
      saveFn = () => saves;
      const store = create();
      openWith(store);
      store.save({ note: 'x' });
      expect(store.saving()).toBe(true);
      loadFn = () => of(result(voucher('DRAFT', 'v2'), 1));
      store.load('v2');
      expect(store.saving()).toBe(false);
      saves.next(result(voucher('DRAFT', 'v1', 'x'), 4));
      expect(store.doc()?.id).toBe('v2');
      expect(store.etag()).toBe('"1"');
      expect(store.saving()).toBe(false);
    });

    it('bắt đầu lưu hủy lần tải lại đang bay (phản hồi cũ không đè kết quả lưu)', () => {
      const loads = new Subject<DocumentResult<Voucher>>();
      const store = create();
      openWith(store);
      loadFn = () => loads;
      store.reload();
      saveFn = () => of(result(voucher('DRAFT', 'v1', 'đã lưu'), 4));
      store.save({ note: 'đã lưu' });
      loads.next(result(voucher('DRAFT', 'v1', 'cũ'), 3));
      expect(store.doc()?.note).toBe('đã lưu');
      expect(store.loading()).toBe(false);
    });
  });

  describe('transition và Idempotency-Key', () => {
    it('mỗi lần chuyển trạng thái một khóa mới hợp lệ; ifMatch là ETag hiện tại', () => {
      const store = create();
      openWith(store);
      const first = new Subject<DocumentResult<Voucher>>();
      transitionFn = () => first;
      store.transition('submit');
      first.next(result(voucher('PENDING_APPROVAL'), 4));
      first.complete();
      const second = new Subject<DocumentResult<Voucher>>();
      transitionFn = () => second;
      store.transition('approve');
      expect(transitionCalls).toHaveLength(2);
      expect(transitionCalls[0]?.action).toBe('submit');
      expect(transitionCalls[0]?.ifMatch).toBe('"3"');
      expect(transitionCalls[1]?.action).toBe('approve');
      expect(transitionCalls[1]?.ifMatch).toBe('"4"');
      expect(transitionCalls[0]?.key).not.toBe(transitionCalls[1]?.key);
      for (const call of transitionCalls) {
        expect(call.key).toMatch(IDEMPOTENCY_KEY_PATTERN);
      }
      expect(transitionCalls[0]?.id).toBe('v1');
    });

    it('thành công: doc và etag lấy từ phản hồi, transitioning true rồi false', () => {
      const store = create();
      openWith(store);
      const subject = new Subject<DocumentResult<Voucher>>();
      transitionFn = () => subject;
      store.transition('submit');
      expect(store.transitioning()).toBe(true);
      subject.next(result(voucher('PENDING_APPROVAL'), 4));
      subject.complete();
      expect(store.transitioning()).toBe(false);
      expect(store.doc()?.status).toBe('PENDING_APPROVAL');
      expect(store.etag()).toBe('"4"');
      expect(store.canEdit()).toBe(false);
    });

    it('retryLast gửi lại đúng khóa và đúng ifMatch của lần đầu, kể cả khi ETag đã đổi', () => {
      const store = create();
      openWith(store);
      const first = new Subject<DocumentResult<Voucher>>();
      transitionFn = () => first;
      store.transition('submit');
      first.error(apiError(503, 'MEP-API-BUSY'));
      expect(store.error()?.code).toBe('MEP-API-BUSY');
      const second = new Subject<DocumentResult<Voucher>>();
      transitionFn = () => second;
      store.retryLast();
      expect(transitionCalls).toHaveLength(2);
      expect(transitionCalls[1]?.key).toBe(transitionCalls[0]?.key);
      expect(transitionCalls[1]?.ifMatch).toBe(transitionCalls[0]?.ifMatch);
      expect(transitionCalls[1]?.action).toBe('submit');
      second.next(result(voucher('PENDING_APPROVAL'), 4));
      second.complete();
      expect(store.doc()?.status).toBe('PENDING_APPROVAL');
      expect(store.error()).toBeNull();
    });

    it('thông báo lỗi tạm thời có nút Thử lại gọi retryLast (cùng khóa)', () => {
      const store = create();
      openWith(store);
      const first = new Subject<DocumentResult<Voucher>>();
      transitionFn = () => first;
      store.transition('submit');
      first.error(apiError(504, 'MEP-WEB-UNEXPECTED'));
      const notice = notifier.error.mock.calls[0]?.[0] as { actions?: { label: string; run: () => void }[] };
      transitionFn = () => new Subject<DocumentResult<Voucher>>();
      notice.actions?.find((a) => a.label === 'Thử lại')?.run();
      expect(transitionCalls).toHaveLength(2);
      expect(transitionCalls[1]?.key).toBe(transitionCalls[0]?.key);
    });

    it('transition sau lỗi tạm thời là lần bấm mới: khóa mới', () => {
      const store = create();
      openWith(store);
      const first = new Subject<DocumentResult<Voucher>>();
      transitionFn = () => first;
      store.transition('submit');
      first.error(apiError(503, 'MEP-API-BUSY'));
      transitionFn = () => new Subject<DocumentResult<Voucher>>();
      store.transition('submit');
      expect(transitionCalls[1]?.key).not.toBe(transitionCalls[0]?.key);
    });

    it('retryLast khi chưa có thao tác nào ném NothingToRetryError', () => {
      const store = create();
      openWith(store);
      expect(() => store.retryLast()).toThrow(NothingToRetryError);
    });

    it('retryLast sau khi đã thành công ném NothingToRetryError', () => {
      const store = create();
      openWith(store);
      transitionFn = () => of(result(voucher('PENDING_APPROVAL'), 4));
      store.transition('submit');
      expect(() => store.retryLast()).toThrow(NothingToRetryError);
    });

    it('retryLast sau lỗi không thử lại được (409 trạng thái) ném NothingToRetryError', () => {
      loadFn = () => of(result(voucher('DRAFT'), 3));
      const store = create();
      store.load('v1');
      const first = new Subject<DocumentResult<Voucher>>();
      transitionFn = () => first;
      store.transition('approve');
      first.error(apiError(403, 'MEP-PLT-SELF-APPROVAL'));
      expect(() => store.retryLast()).toThrow(NothingToRetryError);
    });

    it('chuyển trạng thái thứ hai khi lần trước chưa xong ném CommandPendingError; canTransition tắt', () => {
      const store = create();
      openWith(store);
      store.transition('submit');
      expect(store.canTransition()).toBe(false);
      expect(() => store.transition('approve')).toThrow(CommandPendingError);
      expect(() => store.retryLast()).toThrow(CommandPendingError);
      expect(transitionCalls).toHaveLength(1);
    });

    it('transition khi chưa mở chứng từ là lỗi lập trình', () => {
      const store = create();
      expect(() => store.transition('submit')).toThrow(Error);
      expect(transitionCalls).toHaveLength(0);
    });

    it('canTransition: đúng khi đã mở và rảnh; sai khi đã ghi sổ hoặc đang tải', () => {
      const store = create();
      openWith(store);
      expect(store.canTransition()).toBe(true);
      TestBed.resetTestingModule();
      const posted = create();
      openWith(posted, 'POSTED');
      expect(posted.canTransition()).toBe(false);
      TestBed.resetTestingModule();
      const loading = create();
      loadFn = () => new Subject<DocumentResult<Voucher>>();
      loading.load('v1');
      expect(loading.canTransition()).toBe(false);
    });

    it('chặn bấm đúp: canSave sai trong lúc chuyển trạng thái, save ném CommandPendingError', () => {
      const store = create();
      openWith(store);
      store.transition('submit');
      expect(store.canSave()).toBe(false);
      expect(() => store.save({ note: 'x' })).toThrow(CommandPendingError);
    });

    it('MEP-PLT-DOCUMENT-INVALID-STATE: hiện thông báo và tải lại chứng từ (một lần, không lặp)', () => {
      const store = create();
      openWith(store);
      const first = new Subject<DocumentResult<Voucher>>();
      transitionFn = () => first;
      loadFn = () => of(result(voucher('APPROVED'), 9));
      store.transition('submit');
      first.error(apiError(409, 'MEP-PLT-DOCUMENT-INVALID-STATE'));
      expect(notifier.error).toHaveBeenCalledTimes(1);
      expect(loadCalls).toEqual(['v1', 'v1']);
      expect(store.doc()?.status).toBe('APPROVED');
      expect(store.etag()).toBe('"9"');
      expect(store.transitioning()).toBe(false);
    });

    it('MEP-PLT-SELF-APPROVAL: hiện lỗi, đặt error, không tải lại', () => {
      const store = create();
      openWith(store);
      const first = new Subject<DocumentResult<Voucher>>();
      transitionFn = () => first;
      store.transition('approve');
      first.error(apiError(403, 'MEP-PLT-SELF-APPROVAL'));
      expect(store.error()?.code).toBe('MEP-PLT-SELF-APPROVAL');
      expect(notifier.error).toHaveBeenCalledTimes(1);
      expect((notifier.error.mock.calls[0]?.[0] as { title: string }).title).toBe('Không được tự duyệt');
      expect(loadCalls).toEqual(['v1']);
      expect(store.transitioning()).toBe(false);
    });

    it('409 MEP-API-CONFLICT khi chuyển trạng thái cũng đặt conflict', () => {
      notifier.confirmConflict = vi.fn(() => of('cancel' as const));
      const store = create();
      openWith(store);
      const first = new Subject<DocumentResult<Voucher>>();
      transitionFn = () => first;
      store.transition('submit');
      first.error(apiError(409, 'MEP-API-CONFLICT'));
      expect(store.conflict()).toBe(true);
      expect(notifier.confirmConflict).toHaveBeenCalledTimes(1);
    });

    it('phản hồi chuyển trạng thái của chứng từ đã bị bỏ để mở chứng từ khác bị bỏ qua', () => {
      const store = create();
      openWith(store);
      const first = new Subject<DocumentResult<Voucher>>();
      transitionFn = () => first;
      store.transition('submit');
      loadFn = () => of(result(voucher('DRAFT', 'v2'), 1));
      store.load('v2');
      expect(store.transitioning()).toBe(false);
      first.next(result(voucher('PENDING_APPROVAL', 'v1'), 4));
      expect(store.doc()?.id).toBe('v2');
      expect(() => store.retryLast()).toThrow(NothingToRetryError);
    });
  });

  describe('tải lại theo change feed', () => {
    function started(): Store {
      topic = 'vouchers';
      const store = create();
      openWith(store);
      loadCalls.length = 0;
      return store;
    }

    it('không có topic thì không đăng ký nghe', () => {
      create();
      expect(updates.watch).not.toHaveBeenCalled();
    });

    it('sự kiện có id đang mở và không đang lưu: tải lại, im lặng khi lỗi (không hiện thông báo)', () => {
      const store = started();
      loadFn = () => {
        throw apiError(503, 'MEP-API-BUSY');
      };
      updates.listeners.get('vouchers')?.changed(['v1']);
      expect(loadCalls).toEqual(['v1']);
      expect(store.error()?.code).toBe('MEP-API-BUSY');
      expect(notifier.error).not.toHaveBeenCalled();
      expect(store.doc()?.id).toBe('v1');
    });

    it('sự kiện có id đang mở: doc và etag lấy bản mới', () => {
      const store = started();
      loadFn = () => of(result(voucher('APPROVED', 'v1', 'đã đổi'), 6));
      updates.listeners.get('vouchers')?.changed(['x', 'v1']);
      expect(store.doc()?.status).toBe('APPROVED');
      expect(store.etag()).toBe('"6"');
    });

    it('sự kiện của id khác: không tải lại', () => {
      started();
      updates.listeners.get('vouchers')?.changed(['v2', 'v3']);
      expect(loadCalls).toEqual([]);
    });

    it('chưa mở chứng từ nào: sự kiện không tải gì', () => {
      topic = 'vouchers';
      create();
      updates.listeners.get('vouchers')?.changed(['v1']);
      updates.listeners.get('vouchers')?.reset();
      expect(loadCalls).toEqual([]);
    });

    it('đang lưu: bỏ qua sự kiện (kể cả reset)', () => {
      const store = started();
      saveFn = () => new Subject<DocumentResult<Voucher>>();
      store.save({ note: 'x' });
      updates.listeners.get('vouchers')?.changed(['v1']);
      updates.listeners.get('vouchers')?.reset();
      expect(loadCalls).toEqual([]);
    });

    it('đang chuyển trạng thái: bỏ qua sự kiện', () => {
      const store = started();
      store.transition('submit');
      updates.listeners.get('vouchers')?.changed(['v1']);
      expect(loadCalls).toEqual([]);
    });

    it('đang có xung đột chưa giải quyết: không tải lại ngầm (tránh mất bản sửa của người dùng)', () => {
      notifier.confirmConflict = vi.fn(() => of('cancel' as const));
      const store = started();
      saveFn = () => {
        throw apiError(409, 'MEP-API-CONFLICT');
      };
      // Ngoại lệ đồng bộ của save là lỗi của nguồn: đi qua đường lỗi như bình thường.
      store.save({ note: 'x' });
      expect(store.conflict()).toBe(true);
      loadCalls.length = 0;
      updates.listeners.get('vouchers')?.changed(['v1']);
      expect(loadCalls).toEqual([]);
    });

    it('reset: tải lại chứng từ đang mở', () => {
      started();
      updates.listeners.get('vouchers')?.reset();
      expect(loadCalls).toEqual(['v1']);
    });

    it('hủy đăng ký khi kho bị hủy', () => {
      started();
      TestBed.resetTestingModule();
      expect(updates.unwatched).toEqual(['vouchers']);
    });

    it('sau khi chuyển sang chứng từ khác, sự kiện của chứng từ cũ không tải lại', () => {
      const store = started();
      loadFn = () => of(result(voucher('DRAFT', 'v2'), 1));
      store.load('v2');
      loadCalls.length = 0;
      updates.listeners.get('vouchers')?.changed(['v1']);
      expect(loadCalls).toEqual([]);
      updates.listeners.get('vouchers')?.changed(['v2']);
      expect(loadCalls).toEqual(['v2']);
    });
  });
});
