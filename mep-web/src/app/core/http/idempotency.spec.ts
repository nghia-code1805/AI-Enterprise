import { HttpContext } from '@angular/common/http';
import { Observable, of, Subject, throwError } from 'rxjs';
import { ApiError } from '../errors/api-error';
import {
  CommandPendingError,
  IDEMPOTENCY_KEY,
  IdempotencyKeyError,
  IdempotentCommand,
  withIdempotencyKey,
} from './idempotency';

function apiError(code: string, status = 409): ApiError {
  return new ApiError({ status, code, title: 't', detail: 'd' });
}

describe('withIdempotencyKey', () => {
  it('đặt khóa vào HttpContext; mặc định là null', () => {
    expect(new HttpContext().get(IDEMPOTENCY_KEY)).toBeNull();
    expect(withIdempotencyKey('abc-1').get(IDEMPOTENCY_KEY)).toBe('abc-1');
  });

  it('thêm vào context có sẵn và trả chính context đó', () => {
    const ctx = new HttpContext();
    expect(withIdempotencyKey('k', ctx)).toBe(ctx);
  });

  it.each(['', ' ', 'có dấu', 'a b', 'a/b', 'a'.repeat(129), 'a\nb', 'a,b'])(
    'khóa sai dạng %j là lỗi lập trình (ném IdempotencyKeyError)',
    (key) => {
      expect(() => withIdempotencyKey(key)).toThrow(IdempotencyKeyError);
    },
  );

  it.each(['a', 'a'.repeat(128), 'A-z_0.9:x', '0193a000-0000-7000-8000-00000000000a'])('khóa hợp lệ %s', (key) => {
    expect(withIdempotencyKey(key).get(IDEMPOTENCY_KEY)).toBe(key);
  });
});

describe('IdempotentCommand', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  function keys(): { next: () => string; issued: string[] } {
    const issued: string[] = [];
    return {
      issued,
      next: () => {
        const key = `key-${issued.length + 1}`;
        issued.push(key);
        return key;
      },
    };
  }

  it('hai lần execute dùng hai khóa khác nhau', () => {
    const sent: string[] = [];
    const generator = keys();
    const command = new IdempotentCommand(
      (key) => {
        sent.push(key);
        return of('ok');
      },
      { keyGenerator: generator.next },
    );
    command.execute().subscribe();
    command.execute().subscribe();
    expect(sent).toEqual(['key-1', 'key-2']);
  });

  it('khóa mặc định là UUID (crypto.randomUUID), mỗi lần execute một khóa mới', () => {
    const sent: string[] = [];
    const command = new IdempotentCommand((key) => {
      sent.push(key);
      return of(1);
    });
    command.execute().subscribe();
    command.execute().subscribe();
    expect(sent[0]).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/);
    expect(sent[0]).not.toBe(sent[1]);
  });

  it('retry giữ đúng khóa của lần execute gần nhất, nhiều lần retry cũng vậy', () => {
    const sent: string[] = [];
    const generator = keys();
    const command = new IdempotentCommand(
      (key) => {
        sent.push(key);
        return of('ok');
      },
      { keyGenerator: generator.next },
    );
    command.execute().subscribe();
    command.retry().subscribe();
    command.retry().subscribe();
    expect(sent).toEqual(['key-1', 'key-1', 'key-1']);
    command.execute().subscribe();
    command.retry().subscribe();
    expect(sent.slice(3)).toEqual(['key-2', 'key-2']);
  });

  it('retry khi chưa từng execute là lỗi lập trình (ném ngay, không gửi)', () => {
    const send = vi.fn(() => of('x'));
    const command = new IdempotentCommand(send);
    expect(() => command.retry()).toThrow(/execute/);
    expect(send).not.toHaveBeenCalled();
  });

  it('khóa sinh ra sai dạng thì execute ném IdempotencyKeyError, không gửi', () => {
    const send = vi.fn(() => of('x'));
    const command = new IdempotentCommand(send, { keyGenerator: () => 'có dấu' });
    expect(() => command.execute()).toThrow(IdempotencyKeyError);
    expect(send).not.toHaveBeenCalled();
  });

  it('IN-PROGRESS: gửi lại cùng khóa tối đa 3 lần, cách nhau 2 giây, rồi thành công', async () => {
    const sent: string[] = [];
    let calls = 0;
    const generator = keys();
    const command = new IdempotentCommand<string>(
      (key) => {
        sent.push(key);
        calls += 1;
        return calls <= 3 ? throwError(() => apiError('MEP-API-IDEMPOTENCY-IN-PROGRESS')) : of('xong');
      },
      { keyGenerator: generator.next },
    );
    const results: string[] = [];
    command.execute().subscribe((value) => results.push(value));
    expect(sent).toHaveLength(1);
    await vi.advanceTimersByTimeAsync(1999);
    expect(sent).toHaveLength(1);
    await vi.advanceTimersByTimeAsync(1);
    expect(sent).toHaveLength(2);
    await vi.advanceTimersByTimeAsync(2000);
    expect(sent).toHaveLength(3);
    await vi.advanceTimersByTimeAsync(2000);
    expect(sent).toHaveLength(4);
    expect(sent).toEqual(['key-1', 'key-1', 'key-1', 'key-1']);
    expect(results).toEqual(['xong']);
  });

  it('IN-PROGRESS mãi: sau 3 lần gửi lại (4 lần gửi) báo lỗi, không gửi thêm', async () => {
    const send = vi.fn((): Observable<string> => throwError(() => apiError('MEP-API-IDEMPOTENCY-IN-PROGRESS')));
    const command = new IdempotentCommand(send);
    let failure: unknown;
    command.execute().subscribe({ error: (error: unknown) => (failure = error) });
    await vi.advanceTimersByTimeAsync(10 * 60_000);
    expect(send).toHaveBeenCalledTimes(4);
    expect(failure).toBeInstanceOf(ApiError);
    expect((failure as ApiError).code).toBe('MEP-API-IDEMPOTENCY-IN-PROGRESS');
  });

  it('IDEMPOTENCY-KEY-REUSED (422) không bao giờ tự gửi lại', async () => {
    const send = vi.fn((): Observable<string> => throwError(() => apiError('MEP-API-IDEMPOTENCY-KEY-REUSED', 422)));
    const command = new IdempotentCommand(send);
    let failure: unknown;
    command.execute().subscribe({ error: (error: unknown) => (failure = error) });
    await vi.advanceTimersByTimeAsync(60_000);
    expect(send).toHaveBeenCalledTimes(1);
    expect((failure as ApiError).code).toBe('MEP-API-IDEMPOTENCY-KEY-REUSED');
  });

  it.each([
    ['lỗi khác của MEP', apiError('MEP-API-BUSY', 503)],
    ['lỗi mạng', apiError('MEP-WEB-NETWORK', 0)],
    ['ngoại lệ thường', new Error('x')],
  ])('%s không tự gửi lại (người dùng quyết định, dùng retry())', async (_name, error) => {
    const send = vi.fn((): Observable<string> => throwError(() => error));
    new IdempotentCommand(send).execute().subscribe({ error: () => undefined });
    await vi.advanceTimersByTimeAsync(60_000);
    expect(send).toHaveBeenCalledTimes(1);
  });

  it('hủy đăng ký trong lúc chờ 2 giây của IN-PROGRESS thì không gửi POST nào nữa', async () => {
    const send = vi.fn((): Observable<string> => throwError(() => apiError('MEP-API-IDEMPOTENCY-IN-PROGRESS')));
    const subscription = new IdempotentCommand(send).execute().subscribe({ error: () => undefined });
    expect(send).toHaveBeenCalledTimes(1);
    await vi.advanceTimersByTimeAsync(1000);
    subscription.unsubscribe();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(send).toHaveBeenCalledTimes(1);
  });

  describe('pending và chống bấm đúp', () => {
    it('pending false ban đầu; true từ lúc đăng ký tới khi xong', () => {
      const reply = new Subject<string>();
      const command = new IdempotentCommand(() => reply);
      expect(command.pending()).toBe(false);
      command.execute().subscribe();
      expect(command.pending()).toBe(true);
      reply.next('ok');
      reply.complete();
      expect(command.pending()).toBe(false);
    });

    it('pending về false khi lỗi và khi hủy đăng ký', () => {
      const failing = new IdempotentCommand((): Observable<string> => throwError(() => new Error('x')));
      failing.execute().subscribe({ error: () => undefined });
      expect(failing.pending()).toBe(false);

      const command = new IdempotentCommand(() => new Subject<string>());
      const subscription = command.execute().subscribe();
      expect(command.pending()).toBe(true);
      subscription.unsubscribe();
      expect(command.pending()).toBe(false);
    });

    it('execute khi đang chạy ném CommandPendingError, không sinh khóa mới, không gửi lần hai', () => {
      const sent: string[] = [];
      let n = 0;
      const command = new IdempotentCommand(
        (key) => {
          sent.push(key);
          return new Subject<string>();
        },
        { keyGenerator: () => `key-${(n += 1)}` },
      );
      command.execute().subscribe();
      expect(() => command.execute()).toThrow(CommandPendingError);
      expect(n).toBe(1);
      expect(sent).toEqual(['key-1']);
    });

    it('retry khi đang chạy cũng ném; khóa đang chạy không bị ghi đè', () => {
      const reply = new Subject<string>();
      const sent: string[] = [];
      let n = 0;
      const command = new IdempotentCommand(
        (key) => {
          sent.push(key);
          return reply;
        },
        { keyGenerator: () => `key-${(n += 1)}` },
      );
      command.execute().subscribe();
      expect(() => command.retry()).toThrow(CommandPendingError);
      reply.complete();
      command.retry().subscribe();
      expect(sent).toEqual(['key-1', 'key-1']);
    });

    it('xong rồi thì execute mới được (khóa mới)', () => {
      const sent: string[] = [];
      let n = 0;
      const command = new IdempotentCommand(
        (key) => {
          sent.push(key);
          return of('ok');
        },
        { keyGenerator: () => `key-${(n += 1)}` },
      );
      command.execute().subscribe();
      command.execute().subscribe();
      expect(sent).toEqual(['key-1', 'key-2']);
    });

    it('pending true suốt các lần chờ gửi lại IN-PROGRESS', async () => {
      const send = vi.fn((): Observable<string> => throwError(() => apiError('MEP-API-IDEMPOTENCY-IN-PROGRESS')));
      const command = new IdempotentCommand(send);
      command.execute().subscribe({ error: () => undefined });
      await vi.advanceTimersByTimeAsync(1000);
      expect(command.pending()).toBe(true);
      expect(() => command.execute()).toThrow(CommandPendingError);
      await vi.advanceTimersByTimeAsync(10 * 60_000);
      expect(command.pending()).toBe(false);
    });
  });
});
