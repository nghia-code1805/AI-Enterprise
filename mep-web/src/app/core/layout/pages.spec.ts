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
  const reloadSession = vi.fn(() => Promise.resolve());

  beforeEach(() => {
    status.set('ready');
    retryLogin.mockClear();
    reloadSession.mockClear();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: SessionStore, useValue: { status } },
        { provide: AuthService, useValue: { retryLogin } },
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
  });
});
