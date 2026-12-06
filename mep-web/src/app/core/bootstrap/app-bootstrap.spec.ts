import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { AuthService } from '../auth/auth.service';
import { SessionStore } from '../session/session.store';
import { UpdatesService } from '../updates/updates.service';
import { AppBootstrap } from './app-bootstrap';

type Status = 'idle' | 'loading' | 'ready' | 'error';

describe('AppBootstrap', () => {
  const authenticated = signal(false);
  const loginError = signal(false);
  const status = signal<Status>('idle');
  let authInit: ReturnType<typeof vi.fn>;
  let load: ReturnType<typeof vi.fn>;
  let clear: ReturnType<typeof vi.fn>;
  let start: ReturnType<typeof vi.fn>;
  let stop: ReturnType<typeof vi.fn>;
  let navigateByUrl: ReturnType<typeof vi.fn>;
  let bootstrap: AppBootstrap;

  /** `load()` giả: đặt `status` rồi xong, như `SessionStore` thật (không bao giờ từ chối). */
  const loadsAs = (next: Status) => {
    load.mockImplementation(() => {
      status.set(next);
      return Promise.resolve();
    });
  };

  beforeEach(() => {
    authenticated.set(false);
    loginError.set(false);
    status.set('idle');
    authInit = vi.fn(() => Promise.resolve());
    load = vi.fn();
    clear = vi.fn(() => status.set('idle'));
    start = vi.fn();
    stop = vi.fn();
    loadsAs('ready');
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: { init: authInit, isAuthenticated: authenticated, loginError } },
        { provide: SessionStore, useValue: { load, clear, status } },
        { provide: UpdatesService, useValue: { start, stop } },
      ],
    });
    navigateByUrl = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true) as never;
    bootstrap = TestBed.inject(AppBootstrap);
  });

  /** Chạy effect và các lời hứa đang chờ (mỗi vòng một nhịp macro-task). */
  async function settle(): Promise<void> {
    for (let round = 0; round < 3; round += 1) {
      TestBed.tick();
      await new Promise((resolve) => setTimeout(resolve, 0));
    }
  }

  it('init() chờ AuthService.init() (xử lý callback) rồi mới theo dõi trạng thái đăng nhập', async () => {
    let finishAuth: () => void = () => undefined;
    authInit.mockReturnValue(new Promise<void>((resolve) => (finishAuth = resolve)));
    authenticated.set(true); // trạng thái đã có từ trước (ví dụ token trong sessionStorage)
    const done = bootstrap.init();
    await settle();
    expect(load).not.toHaveBeenCalled();
    finishAuth();
    await done;
    await settle();
    expect(load).toHaveBeenCalledTimes(1);
  });

  it('chưa đăng nhập: không tải phiên, không bật polling', async () => {
    await bootstrap.init();
    await settle();
    expect(load).not.toHaveBeenCalled();
    expect(start).not.toHaveBeenCalled();
  });

  it('đã đăng nhập: tải phiên rồi mới bật polling (đúng một lần)', async () => {
    authenticated.set(true);
    await bootstrap.init();
    await settle();
    expect(load).toHaveBeenCalledTimes(1);
    expect(start).toHaveBeenCalledTimes(1);
    expect(load.mock.invocationCallOrder[0]).toBeLessThan(start.mock.invocationCallOrder[0] as number);
  });

  it('init() không đợi tải phiên: ứng dụng dựng được dù /api/me chậm', async () => {
    authenticated.set(true);
    load.mockReturnValue(new Promise<void>(() => undefined)); // không bao giờ xong
    await expect(bootstrap.init()).resolves.toBeUndefined();
  });

  it('tải phiên lỗi: không bật polling, không tải lại vô hạn; reloadSession() thử lại một lần', async () => {
    authenticated.set(true);
    loadsAs('error');
    await bootstrap.init();
    await settle();
    await settle();
    expect(load).toHaveBeenCalledTimes(1);
    expect(start).not.toHaveBeenCalled();

    loadsAs('ready');
    await bootstrap.reloadSession();
    await settle();
    expect(load).toHaveBeenCalledTimes(2);
    expect(start).toHaveBeenCalledTimes(1);
  });

  it('phiên hồi từ error qua đường khác (ensureLoaded của guard) cũng bật polling, đúng một lần', async () => {
    authenticated.set(true);
    loadsAs('error');
    await bootstrap.init();
    await settle();
    expect(start).not.toHaveBeenCalled();
    status.set('ready'); // guard gọi SessionStore.ensureLoaded() chứ không qua reloadSession()
    await settle();
    expect(start).toHaveBeenCalledTimes(1);
    await settle();
    expect(start).toHaveBeenCalledTimes(1);
  });

  it('phiên rời trạng thái ready (xóa phiên) thì dừng polling', async () => {
    authenticated.set(true);
    await bootstrap.init();
    await settle();
    stop.mockClear();
    status.set('error');
    await settle();
    expect(stop).toHaveBeenCalled();
  });

  it('load() ném lỗi bất ngờ cũng không làm hỏng ứng dụng (nuốt, không bật polling)', async () => {
    authenticated.set(true);
    load.mockRejectedValue(new Error('SECRET'));
    const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    await bootstrap.init();
    await settle();
    await settle();
    expect(start).not.toHaveBeenCalled();
    expect(JSON.stringify(error.mock.calls)).not.toContain('SECRET');
    error.mockRestore();
  });

  it('đăng xuất (hay mất phiên): dừng polling và quên version, xóa phiên', async () => {
    authenticated.set(true);
    await bootstrap.init();
    await settle();
    stop.mockClear();
    clear.mockClear();
    authenticated.set(false);
    await settle();
    expect(stop).toHaveBeenCalledWith({ resetVersion: true });
    expect(clear).toHaveBeenCalledTimes(1);
  });

  it('đăng xuất trong lúc đang tải phiên: không bật polling sau đó', async () => {
    authenticated.set(true);
    let finishLoad: () => void = () => undefined;
    load.mockImplementation(
      () =>
        new Promise<void>((resolve) => {
          finishLoad = () => {
            status.set('ready');
            resolve();
          };
        }),
    );
    await bootstrap.init();
    await settle();
    authenticated.set(false);
    await settle();
    finishLoad();
    await settle();
    expect(start).not.toHaveBeenCalled();
  });

  it('đăng nhập lần nữa (đổi người dùng) bật polling lại từ đầu', async () => {
    await bootstrap.init();
    await settle();
    authenticated.set(true);
    await settle();
    expect(start).toHaveBeenCalledTimes(1);
    authenticated.set(false);
    await settle();
    authenticated.set(true);
    await settle();
    expect(start).toHaveBeenCalledTimes(2);
  });

  it('loginError bật: chuyển sang /dang-nhap-loi (thay thế lịch sử), không lặp khi không đổi', async () => {
    await bootstrap.init();
    await settle();
    expect(navigateByUrl).not.toHaveBeenCalled();
    loginError.set(true);
    await settle();
    expect(navigateByUrl).toHaveBeenCalledExactlyOnceWith('/dang-nhap-loi', { replaceUrl: true });
    await settle();
    expect(navigateByUrl).toHaveBeenCalledTimes(1);
  });

  it('loginError đã đặt từ trước init() (callback hỏng): cũng chuyển sang /dang-nhap-loi', async () => {
    authInit.mockImplementation(() => {
      loginError.set(true);
      return Promise.resolve();
    });
    await bootstrap.init();
    await settle();
    expect(navigateByUrl).toHaveBeenCalledExactlyOnceWith('/dang-nhap-loi', { replaceUrl: true });
  });
});
