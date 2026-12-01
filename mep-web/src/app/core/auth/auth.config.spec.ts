import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { ApplicationInitStatus } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { LogLevel, OidcSecurityService } from 'angular-auth-oidc-client';
import { of } from 'rxjs';
import { AppConfig } from '../config/app-config';
import { buildOidcConfig, provideMepAuth } from './auth.config';

const APP: AppConfig = {
  apiBaseUrl: 'http://localhost:8180',
  oidc: { authority: 'http://localhost:8280/realms/mep', clientId: 'mep-web', scope: 'openid profile email' },
};

describe('buildOidcConfig', () => {
  const config = buildOidcConfig(APP, 'http://localhost:4200');

  it('dùng authorization code + PKCE với client public mep-web', () => {
    expect(config.responseType).toBe('code');
    expect(config.clientId).toBe('mep-web');
    expect(config.authority).toBe('http://localhost:8280/realms/mep');
    expect(config.disablePkce).not.toBe(true);
  });

  it('scope không có offline_access', () => {
    expect(config.scope).toBe('openid profile email');
    expect(config.scope?.split(' ')).not.toContain('offline_access');
  });

  it('từ chối cấu hình có offline_access dù đã qua parse (phòng thủ nhiều lớp)', () => {
    expect(() =>
      buildOidcConfig({ ...APP, oidc: { ...APP.oidc, scope: 'openid offline_access' } }, 'http://localhost:4200'),
    ).toThrowError(/offline_access/);
  });

  it('redirectUrl và postLogoutRedirectUri là origin của giao diện kết thúc bằng /', () => {
    expect(config.redirectUrl).toBe('http://localhost:4200/');
    expect(config.postLogoutRedirectUri).toBe('http://localhost:4200/');
    expect(config.redirectUrl?.endsWith('/')).toBe(true);
  });

  it('mặc định lấy origin của trang đang chạy', () => {
    expect(buildOidcConfig(APP).redirectUrl).toBe(`${window.location.origin}/`);
  });

  it('làm mới bằng refresh token xoay vòng, trước hạn 30 giây', () => {
    expect(config.silentRenew).toBe(true);
    expect(config.useRefreshToken).toBe(true);
    expect(config.renewTimeBeforeTokenExpiresInSeconds).toBe(30);
    expect(config.ignoreNonceAfterRefresh).toBe(true);
    expect(config.allowUnsafeReuseRefreshToken).not.toBe(true);
  });

  it('AuthService sở hữu điều hướng sau callback: thư viện không tự về "/" hay "/unauthorized"', () => {
    expect(config.triggerAuthorizationResultEvent).toBe(true);
  });

  it('không tự gọi userinfo, không dùng secureRoutes của thư viện (interceptor riêng)', () => {
    expect(config.autoUserInfo).toBe(false);
    expect(config.secureRoutes).toEqual([]);
  });

  it('không bật check session iframe và log không hạ xuống mức Debug (log Debug in token)', () => {
    expect(config.startCheckSession).not.toBe(true);
    expect(config.logLevel).toBeDefined();
    expect(config.logLevel).toBeGreaterThanOrEqual(LogLevel.Warn);
  });

  it('không tự đặt khóa nguy hiểm: tắt kiểm issuer, tắt kiểm id token, tắt kiểm iat', () => {
    expect(config.issValidationOff).not.toBe(true);
    expect(config.disableIdTokenValidation).not.toBe(true);
    expect(config.disableIatOffsetValidation).not.toBe(true);
    expect(config.strictIssuerValidationOnWellKnownRetrievalOff).not.toBe(true);
  });
});

describe('provideMepAuth', () => {
  it('gọi AuthService.init() (checkAuth) trước khi ứng dụng khởi động, để xử lý callback đăng nhập', async () => {
    const checkAuth = vi.fn(() => of({ isAuthenticated: false }));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        provideMepAuth(APP),
        { provide: OidcSecurityService, useValue: { checkAuth, authenticated: () => ({ isAuthenticated: false }) } },
      ],
    });
    await TestBed.inject(ApplicationInitStatus).donePromise;
    expect(checkAuth).toHaveBeenCalledTimes(1);
  });
});
