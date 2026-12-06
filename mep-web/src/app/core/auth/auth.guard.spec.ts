import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, Router, RouterStateSnapshot, UrlTree } from '@angular/router';
import { authGuard } from './auth.guard';
import { AuthService } from './auth.service';

describe('authGuard', () => {
  const authenticated = signal(false);
  const login = vi.fn();

  beforeEach(() => {
    authenticated.set(false);
    login.mockReset();
    login.mockReturnValue(true);
    TestBed.configureTestingModule({
      providers: [{ provide: AuthService, useValue: { isAuthenticated: authenticated, login } }],
    });
  });

  function run(url: string): unknown {
    return TestBed.runInInjectionContext(() => authGuard({} as ActivatedRouteSnapshot, { url } as RouterStateSnapshot));
  }

  it('chưa đăng nhập: gọi login với URL đang vào và chặn', () => {
    expect(run('/sales')).toBe(false);
    expect(login).toHaveBeenCalledExactlyOnceWith('/sales');
  });

  it('chưa đăng nhập và login() từ chối (loginError): dẫn tới /dang-nhap-loi thay vì trắng', () => {
    login.mockReturnValue(false);
    const result = run('/sales');
    expect(result).toBeInstanceOf(UrlTree);
    expect(TestBed.inject(Router).serializeUrl(result as UrlTree)).toBe('/dang-nhap-loi');
  });

  it('đã đăng nhập: cho qua, không gọi login', () => {
    authenticated.set(true);
    expect(run('/sales')).toBe(true);
    expect(login).not.toHaveBeenCalled();
  });
});
