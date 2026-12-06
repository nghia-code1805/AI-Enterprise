import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuthService } from '../auth/auth.service';
import { AppBootstrap } from '../bootstrap/app-bootstrap';
import { SessionStore } from '../session/session.store';
import { ForbiddenPage } from './forbidden-page';
import { HomePage } from './home-page';
import { LoginErrorPage } from './login-error-page';
import { NotFoundPage } from './not-found-page';

describe('trang tĩnh của shell', () => {
  const status = signal<'idle' | 'loading' | 'ready' | 'error'>('ready');
  const retryLogin = vi.fn();
  const logout = vi.fn(() => Promise.resolve());
  const redirecting = signal(false);
  const loggingOut = signal(false);
  const logoutFailed = signal(false);
  const reloadSession = vi.fn(() => Promise.resolve());

  beforeEach(() => {
    status.set('ready');
    retryLogin.mockClear();
    logout.mockClear();
    redirecting.set(false);
    loggingOut.set(false);
    logoutFailed.set(false);
    reloadSession.mockClear();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: SessionStore, useValue: { status } },
        {
          provide: AuthService,
          useValue: { retryLogin, logout, redirectingToLogin: redirecting, loggingOut, logoutFailed },
        },
        { provide: AppBootstrap, useValue: { reloadSession } },
      ],
    });
  });

  const render = <T>(type: new () => T) => {
    const fixture = TestBed.createComponent(type);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  };

  describe('trang chủ', () => {
    it('có tiêu đề h1 và hướng dẫn chọn phân hệ', () => {
      const page = render(HomePage);
      expect(page.querySelector('h1')?.textContent).toContain('MEP');
      expect(page.textContent).toContain('menu');
    });
  });

  describe('không có quyền', () => {
    it('phiên bình thường: báo không có quyền, có liên kết về trang chủ, không có nút tải lại', () => {
      const page = render(ForbiddenPage);
      expect(page.querySelector('h1')?.textContent).toContain('Không có quyền');
      expect(page.querySelector('a')?.getAttribute('href')).toBe('/');
      expect(Array.from(page.querySelectorAll('button'))).toHaveLength(0);
    });

    it('phiên tải lỗi (không phải thiếu quyền thật): nói rõ không tải được và có nút "Tải lại"', () => {
      status.set('error');
      const page = render(ForbiddenPage);
      expect(page.querySelector('h1')?.textContent).toContain('Không tải được');
      const button = page.querySelector('button');
      expect(button?.textContent?.trim()).toBe('Tải lại');
      button?.click();
      expect(reloadSession).toHaveBeenCalledTimes(1);
    });
  });

  describe('không tìm thấy', () => {
    it('báo không tìm thấy trang và có liên kết về trang chủ', () => {
      const page = render(NotFoundPage);
      expect(page.querySelector('h1')?.textContent).toContain('Không tìm thấy');
      expect(page.querySelector('a')?.getAttribute('href')).toBe('/');
    });
  });

  describe('đang chuyển tới trang đăng nhập (liên kết sâu khi chưa đăng nhập)', () => {
    it('không hiện "Không tìm thấy trang" mà báo đang chuyển tới trang đăng nhập', () => {
      redirecting.set(true);
      const page = render(NotFoundPage);
      expect(page.textContent).toContain('Đang chuyển tới trang đăng nhập');
      expect(page.textContent).not.toContain('Không tìm thấy');
    });

    it('hết chuyển (cờ tắt) thì trở lại trang 404 bình thường', () => {
      redirecting.set(true);
      const fixture = TestBed.createComponent(NotFoundPage);
      fixture.detectChanges();
      redirecting.set(false);
      fixture.detectChanges();
      expect((fixture.nativeElement as HTMLElement).textContent).toContain('Không tìm thấy');
    });
  });

  describe('lỗi đăng nhập', () => {
    it('hiện thông báo tĩnh và nút "Thử đăng nhập lại" gọi retryLogin một lần', () => {
      const page = render(LoginErrorPage);
      expect(page.querySelector('[data-testid="login-error"]')).not.toBeNull();
      expect(page.querySelector('h1')?.textContent).toContain('Đăng nhập không thành công');
      const button = page.querySelector('button');
      expect(button?.textContent?.trim()).toBe('Thử đăng nhập lại');
      button?.click();
      expect(retryLogin).toHaveBeenCalledTimes(1);
    });

    it('đang đăng xuất: hiện "Đang đăng xuất…" thay cho các nút', () => {
      loggingOut.set(true);
      const page = render(LoginErrorPage);
      expect(page.textContent).toContain('Đang đăng xuất');
      expect(page.querySelectorAll('button')).toHaveLength(0);
    });

    it('đăng xuất không xong: báo lỗi và nút đổi thành "Thử đăng xuất lại"', () => {
      logoutFailed.set(true);
      const page = render(LoginErrorPage);
      expect(page.querySelector('[data-testid="logout-failed"]')?.textContent).toContain('Không đăng xuất được');
      const button = Array.from(page.querySelectorAll('button')).find(
        (b) => b.textContent?.trim() === 'Thử đăng xuất lại',
      );
      expect(button).toBeDefined();
      button?.click();
      expect(logout).toHaveBeenCalledTimes(1);
    });

    it('có nút "Đăng xuất" (đổi tài khoản khi SSO tự đăng nhập lại cùng người dùng) gọi logout()', () => {
      const page = render(LoginErrorPage);
      const button = Array.from(page.querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Đăng xuất');
      expect(button).toBeDefined();
      button?.click();
      expect(logout).toHaveBeenCalledTimes(1);
    });
  });
});
