import { HttpErrorResponse, HttpInterceptorFn, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting, TestRequest } from '@angular/common/http/testing';
import { DOCUMENT } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { API_BASE_URL } from '@api/api-base-url';
import type { UpdatesResponse } from '@api/generated';
import { catchError, throwError } from 'rxjs';
import type { Mock } from 'vitest';
import { toApiError } from '../errors/api-error';
import { SILENT_ERRORS, SKIP_RETRY } from '../http/http-context';
import { UpdatesService } from './updates.service';

const BASE = 'http://localhost:8180';
const PATH = '/api/updates';
const MATCH = (req: { url: string }): boolean => req.url === `${BASE}${PATH}`;
const SEC = 1000;

interface Listener {
  changed: Mock<(ids: readonly string[]) => void>;
  reset: Mock<() => void>;
}

function listener(): Listener {
  return { changed: vi.fn<(ids: readonly string[]) => void>(), reset: vi.fn<() => void>() };
}

function ok(version: string, extra: Partial<UpdatesResponse> = {}): UpdatesResponse {
  return { version, changes: [], hasMore: false, reset: false, ...extra };
}

describe('UpdatesService', () => {
  let service: UpdatesService;
  let http: HttpTestingController;
  let doc: Document;
  let visibility: DocumentVisibilityState;
  let seenContexts: { skipRetry: boolean; silent: boolean }[];

  /** Giống production: lỗi HTTP của lõi đã thành `ApiError` khi tới `UpdatesService`; đồng thời ghi lại context. */
  const recorder: HttpInterceptorFn = (req, next) => {
    seenContexts.push({ skipRetry: req.context.get(SKIP_RETRY), silent: req.context.get(SILENT_ERRORS) });
    return next(req).pipe(
      catchError((error: unknown) =>
        throwError(() =>
          error instanceof HttpErrorResponse ? toApiError(error, { silent: req.context.get(SILENT_ERRORS) }) : error,
        ),
      ),
    );
  };

  beforeEach(() => {
    vi.useFakeTimers();
    seenContexts = [];
    visibility = 'visible';
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([recorder])),
        provideHttpClientTesting(),
        { provide: API_BASE_URL, useValue: BASE },
      ],
    });
    doc = TestBed.inject(DOCUMENT);
    Object.defineProperty(doc, 'visibilityState', { configurable: true, get: () => visibility });
    service = TestBed.inject(UpdatesService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    // Dọn luôn chạy dù http.verify() ném: một test hỏng không kéo các test sau đỏ theo. Hook afterEach ném thì vitest bỏ
    // các hook còn lại, trong đó có lần reset TestBed của Angular (đăng ký ở gốc): phải reset ở đây.
    try {
      service.stop({ resetVersion: true });
      http.verify();
    } finally {
      delete (doc as unknown as Record<string, unknown>)['visibilityState'];
      vi.useRealTimers();
      TestBed.resetTestingModule();
    }
  });

  function setVisibility(state: DocumentVisibilityState): void {
    visibility = state;
    doc.dispatchEvent(new Event('visibilitychange'));
  }

  function expectPoll(): TestRequest {
    return http.expectOne(MATCH);
  }

  function none(): void {
    http.expectNone(MATCH);
  }

  async function tick(ms: number): Promise<void> {
    await vi.advanceTimersByTimeAsync(ms);
  }

  function fail(req: TestRequest, status: number): void {
    req.flush({ code: 'MEP-API-INTERNAL', title: 'x', detail: 'x' }, { status, statusText: 'x' });
  }

  describe('nhịp hỏi', () => {
    it('lần đầu hỏi ngay và không có since', () => {
      service.start();
      const req = expectPoll();
      expect(req.request.method).toBe('GET');
      expect(req.request.params.has('since')).toBe(false);
      req.flush(ok('7'));
    });

    it('watchAny: một lần gọi cho mỗi phản hồi có gì đổi, kể cả reset; bên nghe lỗi không ảnh hưởng bên khác', async () => {
      vi.spyOn(console, 'error').mockImplementation(() => undefined);
      const any = vi.fn();
      service.watchAny(() => {
        throw new Error('hỏng');
      });
      const cancel = service.watchAny(any);
      service.start();
      expectPoll().flush(ok('1'));
      expect(any).not.toHaveBeenCalled();
      await tick(15_000);
      const changes = [
        { topic: 'a', ids: ['1'] },
        { topic: 'b', ids: ['2'] },
      ] as unknown as UpdatesResponse['changes'];
      expectPoll().flush(ok('2', { changes }));
      expect(any).toHaveBeenCalledTimes(1);
      await tick(15_000);
      expectPoll().flush(ok('3', { reset: true }));
      expect(any).toHaveBeenCalledTimes(2);
      cancel();
      await tick(15_000);
      expectPoll().flush(ok('4', { changes }));
      expect(any).toHaveBeenCalledTimes(2);
      vi.mocked(console.error).mockRestore();
    });

    it('gắn SKIP_RETRY và SILENT_ERRORS cho request polling', () => {
      service.start();
      expectPoll().flush(ok('7'));
      expect(seenContexts).toEqual([{ skipRetry: true, silent: true }]);
    });

    it('không request ở 14 999 ms, đúng một request ở 15 000 ms có since là version trước', async () => {
      service.start();
      expectPoll().flush(ok('7'));
      await tick(14_999);
      none();
      await tick(1);
      const req = expectPoll();
      expect(req.request.params.get('since')).toBe('7');
      req.flush(ok('8'));
      await tick(14_999);
      none();
      await tick(1);
      expect(expectPoll().request.params.get('since')).toBe('8');
    });

    it('không bao giờ dùng setInterval', async () => {
      const spy = vi.spyOn(globalThis, 'setInterval');
      service.start();
      expectPoll().flush(ok('1'));
      await tick(15 * SEC);
      expectPoll().flush(ok('1'));
      expect(spy).not.toHaveBeenCalled();
    });

    it('start() hai lần: mỗi chu kỳ một request, không thêm vòng hay trình nghe thứ hai', async () => {
      const add = vi.spyOn(doc, 'addEventListener');
      service.start();
      service.start();
      expect(add.mock.calls.filter(([type]) => type === 'visibilitychange')).toHaveLength(1);
      expectPoll().flush(ok('1'));
      service.start();
      none();
      await tick(15 * SEC);
      expectPoll().flush(ok('1'));
      await tick(15 * SEC);
      expectPoll().flush(ok('1'));
    });

    it('pollNow khi còn request đang bay thì bỏ qua (không chồng request)', () => {
      service.start();
      const req = expectPoll();
      // Gọi lại qua một lần ẩn rồi hiện trong lúc request đang bay.
      setVisibility('hidden');
      setVisibility('visible');
      none();
      req.flush(ok('1'));
    });

    it('running là signal: false → true → false', () => {
      expect(service.running()).toBe(false);
      service.start();
      expect(service.running()).toBe(true);
      expectPoll().flush(ok('1'));
      service.stop();
      expect(service.running()).toBe(false);
    });
  });

  describe('tab ẩn', () => {
    it('ẩn 5 phút thì không có request, hiện lại thì hỏi ngay một lần', async () => {
      service.start();
      expectPoll().flush(ok('3'));
      await tick(5 * SEC);
      setVisibility('hidden');
      await tick(5 * 60 * SEC);
      none();
      setVisibility('visible');
      const req = expectPoll();
      expect(req.request.params.get('since')).toBe('3');
      req.flush(ok('3'));
      none();
      await tick(15 * SEC);
      expectPoll().flush(ok('3'));
    });

    it('start() khi tab đang ẩn: không request cho tới khi hiện', async () => {
      visibility = 'hidden';
      service.start();
      expect(service.running()).toBe(true);
      await tick(60 * SEC);
      none();
      setVisibility('visible');
      expectPoll().flush(ok('1'));
    });

    it('ẩn khi request đang bay: request chạy tiếp nhưng không hẹn vòng mới; hiện lại thì hỏi ngay', async () => {
      service.start();
      const req = expectPoll();
      setVisibility('hidden');
      req.flush(ok('4'));
      await tick(10 * 60 * SEC);
      none();
      setVisibility('visible');
      expect(expectPoll().request.params.get('since')).toBe('4');
    });

    it('ẩn rồi hiện khi request đang bay: không hẹn thêm timer thứ hai', async () => {
      service.start();
      const req = expectPoll();
      setVisibility('hidden');
      setVisibility('visible');
      req.flush(ok('4'));
      await tick(14_999);
      none();
      await tick(1);
      expectPoll().flush(ok('4'));
      await tick(15 * SEC);
      expectPoll().flush(ok('4'));
    });

    it('ẩn hủy timer đang chờ', async () => {
      service.start();
      expectPoll().flush(ok('1'));
      await tick(10 * SEC);
      setVisibility('hidden');
      await tick(20 * SEC);
      none();
    });

    it('chỉ khi running mới hỏi lại lúc hiện', () => {
      setVisibility('hidden');
      setVisibility('visible');
      none();
    });
  });

  describe('lỗi và giãn cách', () => {
    it('giãn 30/60/120/240/300/300 giây rồi thành công đưa về 15 giây', async () => {
      service.start();
      fail(expectPoll(), 500);
      for (const wait of [30, 60, 120, 240, 300, 300]) {
        await tick(wait * SEC - 1);
        none();
        await tick(1);
        fail(expectPoll(), 500);
      }
      // Sau lỗi thứ 7 vẫn trần 300 giây.
      await tick(300 * SEC - 1);
      none();
      await tick(1);
      expectPoll().flush(ok('9'));
      // Thành công: về 15 giây.
      await tick(14_999);
      none();
      await tick(1);
      expectPoll().flush(ok('9'));
    });

    it.each([
      ['thân là object rỗng', {}],
      ['thân null', null],
      ['thiếu changes', { version: '9', hasMore: false, reset: false }],
      ['version rỗng', { version: '', changes: [], hasMore: false, reset: false }],
      ['version không phải chuỗi', { version: 9, changes: [], hasMore: false, reset: false }],
      ['change sai dạng', { version: '9', changes: [{ topic: 1, ids: 'x' }], hasMore: false, reset: false }],
    ])('200 sai dạng (%s) tính là lỗi: giãn cách, giữ version cũ, vòng không chết', async (_name, body) => {
      const a = listener();
      service.watch('t', a);
      service.start();
      expectPoll().flush(ok('7'));
      await tick(15 * SEC);
      expectPoll().flush(body);
      expect(a.changed).not.toHaveBeenCalled();
      expect(a.reset).not.toHaveBeenCalled();
      expect(service.running()).toBe(true);
      await tick(30 * SEC - 1);
      none();
      await tick(1);
      const next = expectPoll();
      expect(next.request.params.get('since')).toBe('7');
      next.flush(ok('8'));
      await tick(15 * SEC);
      expect(expectPoll().request.params.get('since')).toBe('8');
    });

    it('hiện lại tab khi đang giãn cách không hỏi ngay mà chờ phần còn lại của giãn cách', async () => {
      service.start();
      fail(expectPoll(), 500);
      await tick(10 * SEC);
      setVisibility('hidden');
      await tick(10 * SEC);
      setVisibility('visible');
      none();
      await tick(10 * SEC - 1);
      none();
      await tick(1);
      expectPoll().flush(ok('1'));
    });

    it('sau 3 lần lỗi, ẩn rồi hiện tab không tạo request ngay', async () => {
      service.start();
      fail(expectPoll(), 503);
      await tick(30 * SEC);
      fail(expectPoll(), 503);
      await tick(60 * SEC);
      fail(expectPoll(), 503);
      setVisibility('hidden');
      setVisibility('visible');
      none();
      await tick(120 * SEC - 1);
      none();
      await tick(1);
      expectPoll().flush(ok('1'));
    });

    it('hiện lại tab khi giãn cách đã quá hạn (ẩn lâu) thì hỏi ngay', async () => {
      service.start();
      fail(expectPoll(), 500);
      setVisibility('hidden');
      await tick(60 * SEC);
      setVisibility('visible');
      expectPoll().flush(ok('1'));
    });

    it('hiện lại tab khi có request đang bay không hẹn thêm timer', async () => {
      service.start();
      fail(expectPoll(), 500);
      await tick(30 * SEC);
      const inFlight = expectPoll();
      setVisibility('hidden');
      setVisibility('visible');
      none();
      fail(inFlight, 500);
      await tick(60 * SEC - 1);
      none();
      await tick(1);
      expectPoll().flush(ok('1'));
    });

    it('lỗi mạng (status 0) cũng giãn cách và không dừng vòng', async () => {
      service.start();
      expectPoll().error(new ProgressEvent('error'));
      await tick(29_999);
      none();
      await tick(1);
      expectPoll().flush(ok('1'));
    });

    it('connectionLost bật sau 3 lỗi liền, tắt khi thành công', async () => {
      service.start();
      fail(expectPoll(), 503);
      expect(service.connectionLost()).toBe(false);
      await tick(30 * SEC);
      fail(expectPoll(), 503);
      expect(service.connectionLost()).toBe(false);
      await tick(60 * SEC);
      fail(expectPoll(), 502);
      expect(service.connectionLost()).toBe(true);
      await tick(120 * SEC);
      expectPoll().flush(ok('1'));
      expect(service.connectionLost()).toBe(false);
    });

    it('thành công giữa chừng đưa bộ đếm lỗi về 0', async () => {
      service.start();
      fail(expectPoll(), 500);
      await tick(30 * SEC);
      fail(expectPoll(), 500);
      await tick(60 * SEC);
      expectPoll().flush(ok('1'));
      await tick(15 * SEC);
      fail(expectPoll(), 500);
      // Lại là lỗi đầu tiên: 30 giây, không phải 120.
      await tick(30 * SEC);
      expectPoll().flush(ok('1'));
    });

    it('401 dừng hẳn vòng: running false, không hẹn lại, không đăng nhập thêm', async () => {
      service.start();
      fail(expectPoll(), 401);
      expect(service.running()).toBe(false);
      await tick(10 * 60 * SEC);
      none();
    });

    it('401 giữ version (stop thường) nên start lại tiếp tục từ version cũ', async () => {
      service.start();
      expectPoll().flush(ok('12'));
      await tick(15 * SEC);
      fail(expectPoll(), 401);
      service.start();
      expect(expectPoll().request.params.get('since')).toBe('12');
    });
  });

  describe('stop', () => {
    it('stop() hủy timer; không request nữa', async () => {
      service.start();
      expectPoll().flush(ok('1'));
      service.stop();
      await tick(60 * SEC);
      none();
    });

    it('stop() khi request đang bay: phản hồi bị bỏ, listener không được gọi, không hẹn lại', async () => {
      const l = listener();
      service.watch('orders', l);
      service.start();
      const req = expectPoll();
      service.stop();
      expect(req.cancelled).toBe(true);
      await tick(10 * 60 * SEC);
      none();
      expect(l.changed).not.toHaveBeenCalled();
      expect(l.reset).not.toHaveBeenCalled();
    });

    it('stop() thường giữ version: start lại gửi since cũ', () => {
      service.start();
      expectPoll().flush(ok('21'));
      service.stop();
      service.start();
      expect(expectPoll().request.params.get('since')).toBe('21');
    });

    it('stop({ resetVersion: true }) rồi start lần sau không có since', () => {
      service.start();
      expectPoll().flush(ok('21'));
      service.stop({ resetVersion: true });
      service.start();
      expect(expectPoll().request.params.has('since')).toBe(false);
    });

    it('đổi người dùng: stop({ resetVersion: true }) khi có request đang bay thì phản hồi cũ không ghi đè version mới', async () => {
      service.start();
      expectPoll().flush(ok('50'));
      await tick(15 * SEC);
      const stale = expectPoll();
      service.stop({ resetVersion: true });
      service.start();
      const fresh = expectPoll();
      expect(fresh.request.params.has('since')).toBe(false);
      expect(stale.cancelled).toBe(true);
      fresh.flush(ok('3'));
      await tick(15 * SEC);
      expect(expectPoll().request.params.get('since')).toBe('3');
    });

    it('stop() xóa trình nghe visibilitychange; hiện lại sau stop không hỏi', () => {
      const remove = vi.spyOn(doc, 'removeEventListener');
      service.start();
      expectPoll().flush(ok('1'));
      service.stop();
      expect(remove.mock.calls.filter(([type]) => type === 'visibilitychange')).toHaveLength(1);
      setVisibility('hidden');
      setVisibility('visible');
      none();
    });

    it('stop() khi không chạy là vô hại', () => {
      expect(() => service.stop()).not.toThrow();
      expect(() => service.stop({ resetVersion: true })).not.toThrow();
    });

    it('stop() đưa connectionLost về false và bộ đếm lỗi về 0', async () => {
      service.start();
      fail(expectPoll(), 500);
      await tick(30 * SEC);
      fail(expectPoll(), 500);
      await tick(60 * SEC);
      fail(expectPoll(), 500);
      expect(service.connectionLost()).toBe(true);
      service.stop();
      expect(service.connectionLost()).toBe(false);
      service.start();
      fail(expectPoll(), 500);
      await tick(30 * SEC - 1);
      none();
      await tick(1);
      expectPoll().flush(ok('1'));
    });

    it('hủy service (DestroyRef) cũng gỡ trình nghe và dừng', () => {
      const remove = vi.spyOn(doc, 'removeEventListener');
      service.start();
      expectPoll().flush(ok('1'));
      TestBed.resetTestingModule();
      expect(remove.mock.calls.some(([type]) => type === 'visibilitychange')).toBe(true);
    });
  });

  describe('changes, reset, hasMore', () => {
    it('gom changes theo topic, giữ thứ tự id, gọi đúng listener của topic', () => {
      const orders = listener();
      const invoices = listener();
      const other = listener();
      service.watch('orders', orders);
      service.watch('invoices', invoices);
      service.watch('other', other);
      service.start();
      expectPoll().flush(
        ok('5', {
          changes: [
            { topic: 'orders', ids: ['a', 'b'] },
            { topic: 'invoices', ids: ['x'] },
            { topic: 'orders', ids: ['c'] },
          ],
        }),
      );
      expect(orders.changed).toHaveBeenCalledTimes(1);
      expect(orders.changed).toHaveBeenCalledWith(['a', 'b', 'c']);
      expect(invoices.changed).toHaveBeenCalledWith(['x']);
      expect(other.changed).not.toHaveBeenCalled();
      expect(orders.reset).not.toHaveBeenCalled();
    });

    it('nhiều listener của một topic đều được gọi', () => {
      const a = listener();
      const b = listener();
      service.watch('orders', a);
      service.watch('orders', b);
      service.start();
      expectPoll().flush(ok('5', { changes: [{ topic: 'orders', ids: ['a'] }] }));
      expect(a.changed).toHaveBeenCalledWith(['a']);
      expect(b.changed).toHaveBeenCalledWith(['a']);
    });

    it('không có thay đổi thì không gọi listener nào', () => {
      const l = listener();
      service.watch('orders', l);
      service.start();
      expectPoll().flush(ok('5'));
      expect(l.changed).not.toHaveBeenCalled();
      expect(l.reset).not.toHaveBeenCalled();
    });

    it('reset=true: mọi listener của mọi topic nhận reset(), không ai nhận changed, lần sau dùng version mới', async () => {
      const a = listener();
      const b = listener();
      service.watch('orders', a);
      service.watch('invoices', b);
      service.start();
      expectPoll().flush(ok('5'));
      await tick(15 * SEC);
      expectPoll().flush(ok('900', { reset: true, changes: [{ topic: 'orders', ids: ['z'] }] }));
      expect(a.reset).toHaveBeenCalledTimes(1);
      expect(b.reset).toHaveBeenCalledTimes(1);
      expect(a.changed).not.toHaveBeenCalled();
      expect(b.changed).not.toHaveBeenCalled();
      await tick(15 * SEC);
      expect(expectPoll().request.params.get('since')).toBe('900');
    });

    it('hasMore: hỏi ngay với version mới, dừng sau 10 lần liền rồi hẹn 15 giây', async () => {
      let version = 100;
      service.start();
      expectPoll().flush(ok(String(version), { hasMore: true }));
      for (let i = 1; i <= 10; i++) {
        const req = expectPoll();
        expect(req.request.params.get('since')).toBe(String(version));
        version++;
        req.flush(ok(String(version), { hasMore: true }));
      }
      none();
      await tick(14_999);
      none();
      await tick(1);
      expect(expectPoll().request.params.get('since')).toBe(String(version));
    });

    it('hasMore: bộ đếm lần hỏi tiếp về 0 khi một lần hỏi không còn hasMore', async () => {
      service.start();
      expectPoll().flush(ok('1', { hasMore: true }));
      for (let i = 0; i < 5; i++) {
        expectPoll().flush(ok('1', { hasMore: true }));
      }
      expectPoll().flush(ok('1'));
      none();
      await tick(15 * SEC);
      // Chuỗi mới được phép đủ 10 lần hỏi tiếp.
      expectPoll().flush(ok('1', { hasMore: true }));
      for (let i = 0; i < 10; i++) {
        expectPoll().flush(ok('1', { hasMore: true }));
      }
      none();
    });

    it('hasMore khi tab đã ẩn: không hỏi tiếp, hiện lại thì hỏi', () => {
      service.start();
      const req = expectPoll();
      setVisibility('hidden');
      req.flush(ok('1', { hasMore: true }));
      none();
      setVisibility('visible');
      expectPoll().flush(ok('1'));
    });

    it('version vượt 2^53 đi qua nguyên vẹn dạng chuỗi', async () => {
      service.start();
      expectPoll().flush(ok('9007199254740993'));
      await tick(15 * SEC);
      const req = expectPoll();
      expect(req.request.params.get('since')).toBe('9007199254740993');
      expect(req.request.urlWithParams).toContain('since=9007199254740993');
      req.flush(ok('9007199254740993'));
    });
  });

  describe('watch', () => {
    it('watch trả hàm hủy; hủy rồi thì không còn được gọi', () => {
      const l = listener();
      const stop = service.watch('orders', l);
      service.start();
      expectPoll().flush(ok('1', { changes: [{ topic: 'orders', ids: ['a'] }] }));
      expect(l.changed).toHaveBeenCalledTimes(1);
      stop();
      stop();
      service.stop();
      service.start();
      expectPoll().flush(ok('2', { changes: [{ topic: 'orders', ids: ['b'] }], reset: false }));
      expect(l.changed).toHaveBeenCalledTimes(1);
      expect(l.reset).not.toHaveBeenCalled();
    });

    it('hủy một listener không ảnh hưởng listener khác cùng topic', () => {
      const a = listener();
      const b = listener();
      const stopA = service.watch('orders', a);
      service.watch('orders', b);
      stopA();
      service.start();
      expectPoll().flush(ok('1', { changes: [{ topic: 'orders', ids: ['a'] }] }));
      expect(a.changed).not.toHaveBeenCalled();
      expect(b.changed).toHaveBeenCalledTimes(1);
    });

    it('listener tự hủy trong callback là an toàn; listener khác vẫn được gọi', () => {
      const second = listener();
      let cancel: () => void = () => undefined;
      const first = {
        changed: vi.fn(() => cancel()),
        reset: vi.fn(),
      };
      cancel = service.watch('orders', first);
      service.watch('orders', second);
      service.start();
      expectPoll().flush(ok('1', { changes: [{ topic: 'orders', ids: ['a'] }] }));
      expect(first.changed).toHaveBeenCalledTimes(1);
      expect(second.changed).toHaveBeenCalledTimes(1);
    });

    it('listener bị hủy bởi listener trước trong cùng lượt phát thì không bị gọi', () => {
      let cancelSecond: () => void = () => undefined;
      const second = listener();
      const first = { changed: vi.fn(() => cancelSecond()), reset: vi.fn() };
      service.watch('orders', first);
      cancelSecond = service.watch('orders', second);
      service.start();
      expectPoll().flush(ok('1', { changes: [{ topic: 'orders', ids: ['a'] }] }));
      expect(second.changed).not.toHaveBeenCalled();
    });

    it('listener ném lỗi không chặn listener khác và không chặn vòng hỏi (changed lẫn reset)', async () => {
      const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
      const bad = {
        changed: vi.fn(() => {
          throw new Error('hỏng');
        }),
        reset: vi.fn(() => {
          throw new Error('hỏng');
        }),
      };
      const good = listener();
      service.watch('orders', bad);
      service.watch('orders', good);
      service.start();
      expectPoll().flush(ok('1', { changes: [{ topic: 'orders', ids: ['a'] }] }));
      expect(good.changed).toHaveBeenCalledWith(['a']);
      expect(error).toHaveBeenCalledTimes(1);
      await tick(15 * SEC);
      expectPoll().flush(ok('2', { reset: true }));
      expect(good.reset).toHaveBeenCalledTimes(1);
      expect(error).toHaveBeenCalledTimes(2);
      await tick(15 * SEC);
      expectPoll().flush(ok('3'));
    });

    it('listener gọi stop() trong callback thì không hẹn vòng mới', async () => {
      service.watch('orders', {
        changed: () => service.stop(),
        reset: () => undefined,
      });
      service.start();
      expectPoll().flush(ok('1', { changes: [{ topic: 'orders', ids: ['a'] }] }));
      await tick(60 * SEC);
      none();
    });

    it('listener gọi stop() rồi start() trong callback không tạo hai vòng', async () => {
      service.watch('orders', {
        changed: () => {
          service.stop({ resetVersion: true });
          service.start();
        },
        reset: () => undefined,
      });
      service.start();
      expectPoll().flush(ok('1', { changes: [{ topic: 'orders', ids: ['a'] }] }));
      // start() trong callback đã hỏi ngay một request mới (chưa có since).
      const fresh = expectPoll();
      expect(fresh.request.params.has('since')).toBe(false);
      fresh.flush(ok('1'));
      await tick(15 * SEC);
      expectPoll().flush(ok('1'));
    });
  });
});
