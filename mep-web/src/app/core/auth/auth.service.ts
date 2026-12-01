import { computed, inject, Injectable, Signal } from '@angular/core';
import { Router } from '@angular/router';
import { OidcSecurityService } from 'angular-auth-oidc-client';
import { firstValueFrom, Observable } from 'rxjs';

/** Khóa `sessionStorage` giữ đường dẫn cần về sau khi đăng nhập xong (dùng một lần). */
export const RETURN_URL_KEY = 'mep.returnUrl';

/**
 * Chỉ nhận đường dẫn nội bộ của ứng dụng (bắt đầu bằng đúng một `/`); mọi thứ khác về `'/'`. Chặn open redirect:
 * URL tuyệt đối, `//host`, `/\host`, `javascript:`, ký tự điều khiển (trình duyệt bỏ tab/xuống dòng khi phân tích
 * URL nên `/\t/evil.test` thành `//evil.test`) và khoảng trắng đầu/cuối.
 */
export function safeReturnUrl(value: unknown): string {
  if (typeof value !== 'string' || !value.startsWith('/') || value.startsWith('//') || value.startsWith('/\\')) {
    return '/';
  }
  for (const char of value) {
    const code = char.codePointAt(0) ?? 0;
    // Khoảng trắng, ký tự điều khiển (<= 0x20, 0x7f) và dấu \ (trình duyệt coi như /) không có trong đường dẫn hợp lệ.
    if (code <= 0x20 || code === 0x7f || char === '\\') {
      return '/';
    }
  }
  try {
    // Phân giải thử so với một origin giả: kết quả phải vẫn ở origin đó.
    const base = 'http://return-url.invalid';
    return new URL(value, base).origin === base ? value : '/';
  } catch {
    return '/';
  }
}

/** `sessionStorage` có thể ném lỗi (bị chặn, chế độ riêng tư, đầy): mọi thao tác bọc try/catch, lỗi thì bỏ qua. */
function storageRead(key: string): string | null {
  try {
    return sessionStorage.getItem(key);
  } catch {
    return null;
  }
}

function storageWrite(key: string, value: string): void {
  try {
    sessionStorage.setItem(key, value);
  } catch {
    // Không lưu được thì sau đăng nhập về "/" thay vì trang đang vào: chấp nhận được.
  }
}

function storageRemove(key: string): void {
  try {
    sessionStorage.removeItem(key);
  } catch {
    // Như trên.
  }
}

/**
 * Đăng nhập Keycloak (authorization code + PKCE) bằng `angular-auth-oidc-client`. Token do thư viện giữ ở
 * `sessionStorage` của tab; service này không đọc, không ghi và không log token (chỉ `accessToken()` đưa cho
 * interceptor).
 */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly oidc = inject(OidcSecurityService);
  private readonly router = inject(Router);

  readonly isAuthenticated: Signal<boolean> = computed(() => this.oidc.authenticated().isAuthenticated);

  /** Access token hiện tại (chuỗi rỗng nếu chưa đăng nhập). Chỉ `authTokenInterceptor` dùng. */
  accessToken(): Observable<string> {
    return this.oidc.getAccessToken();
  }

  /**
   * Chạy lúc khởi động: nếu URL là callback của Keycloak thì đổi `code` lấy token, rồi về `returnUrl` đã lưu lúc
   * `login`. Không bao giờ từ chối (ứng dụng vẫn dựng, người dùng ở trạng thái chưa đăng nhập; guard sẽ gửi đi đăng
   * nhập lại); lỗi chỉ ghi một dòng cố định, không kèm nội dung lỗi (URL callback có `code`).
   */
  async init(): Promise<void> {
    let authenticated = false;
    try {
      const result = await firstValueFrom(this.oidc.checkAuth());
      authenticated = result.isAuthenticated;
    } catch {
      console.error('Không xác nhận được phiên đăng nhập; cần đăng nhập lại.');
    }
    const stored = storageRead(RETURN_URL_KEY);
    storageRemove(RETURN_URL_KEY);
    if (authenticated && stored !== null) {
      const target = safeReturnUrl(stored);
      if (target !== '/') {
        await this.router.navigateByUrl(target);
      }
    }
  }

  /** Chuyển sang trang đăng nhập của Keycloak; sau khi xong quay về `returnUrl` (chỉ đường dẫn nội bộ). */
  login(returnUrl?: string): void {
    const target = returnUrl === undefined ? '/' : safeReturnUrl(returnUrl);
    if (target === '/') {
      storageRemove(RETURN_URL_KEY);
    } else {
      storageWrite(RETURN_URL_KEY, target);
    }
    this.oidc.authorize();
  }

  /**
   * Thu hồi refresh token và access token ở Keycloak, xóa token cục bộ rồi đăng xuất khỏi phiên SSO (chuyển hướng
   * tới `end_session_endpoint`, về `${origin}/`). Thư viện ném lỗi *trước khi* đăng xuất nếu thu hồi thất bại, nên ở
   * đây rơi về `logoff()` (vẫn đăng xuất SSO), rồi cuối cùng `logoffLocal()`: người dùng luôn thoát được.
   */
  async logout(): Promise<void> {
    storageRemove(RETURN_URL_KEY);
    try {
      await firstValueFrom(this.oidc.logoffAndRevokeTokens());
      return;
    } catch {
      console.error('Không thu hồi được token ở máy chủ đăng nhập; đăng xuất không thu hồi.');
    }
    try {
      await firstValueFrom(this.oidc.logoff());
    } catch {
      this.oidc.logoffLocal();
    }
  }
}
