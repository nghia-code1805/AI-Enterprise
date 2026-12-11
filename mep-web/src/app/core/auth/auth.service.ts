import { DOCUMENT } from '@angular/common';
import { computed, inject, Injectable, InjectionToken, signal, Signal } from '@angular/core';
import { Router } from '@angular/router';
import { OidcSecurityService } from 'angular-auth-oidc-client';
import { defer, firstValueFrom, Observable } from 'rxjs';

/** Khóa `sessionStorage` giữ đường dẫn cần về sau khi đăng nhập xong (dùng một lần). */
export const RETURN_URL_KEY = 'mep.returnUrl';
/** Khóa `sessionStorage`: thời điểm (ISO) của lần tự động chuyển sang Keycloak gần nhất, chưa có đăng nhập thành công. */
export const AUTO_LOGIN_AT_KEY = 'mep.autoLoginAt';
/** Khóa `sessionStorage`: thời điểm (ISO) callback đăng nhập thất bại gần nhất. */
export const LOGIN_FAILED_AT_KEY = 'mep.loginFailedAt';
/** Hai lần tự động chuyển sang Keycloak, hay một callback thất bại rồi một lần chuyển, phải cách nhau ít nhất chừng này. */
export const AUTO_LOGIN_WINDOW_MS = 30_000;

/** Chờ chừng này sau `authorize()` mà trang vẫn còn thì coi như chuyển hướng không xảy ra (lỗi âm thầm). */
export const REDIRECT_WAIT_MS = 10_000;

/** Sau `logout()` mà trang chưa rời đi (hoặc `logoff` treo) chừng này thì coi là đăng xuất không xong: không kẹt "Đang đăng xuất". */
export const LOGOUT_WAIT_MS = 10_000;

/** Đồng hồ (mili giây từ epoch) tiêm được để test vòng chống lặp đăng nhập. */
export const NOW_MS = new InjectionToken<() => number>('NOW_MS', {
  providedIn: 'root',
  factory: () => () => Date.now(),
});

/** Tham số do Keycloak thêm vào URL callback; không bao giờ được lưu vào `returnUrl`. */
const AUTH_CALLBACK_PARAMS = ['code', 'state', 'session_state', 'iss', 'error', 'error_description'] as const;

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

/**
 * `safeReturnUrl` rồi bỏ các tham số callback của Keycloak (`code`, `state`, `session_state`, `iss`, `error`,
 * `error_description`) khỏi query: URL đang vào có thể chính là URL callback hỏng, và đưa `code`/`state` cũ vào
 * `returnUrl` sẽ làm callback kế tiếp bị nhận nhầm. Route của ứng dụng vì thế không được dùng query `state` hay `code`.
 */
export function cleanReturnUrl(value: unknown): string {
  const safe = safeReturnUrl(value);
  const url = new URL(safe, 'http://return-url.invalid');
  for (const name of AUTH_CALLBACK_PARAMS) {
    url.searchParams.delete(name);
  }
  return safeReturnUrl(`${url.pathname}${url.search}${url.hash}`);
}

/** URL có dạng callback của Keycloak: `state` kèm `code` (thành công) hoặc `error` (từ chối, lỗi). */
export function isAuthCallbackUrl(href: string): boolean {
  try {
    const params = new URL(href).searchParams;
    return params.has('state') && (params.has('code') || params.has('error'));
  } catch {
    return false;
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
    // Không lưu được thì sau đăng nhập về "/" thay vì trang đang vào; vòng chống lặp chỉ còn giữ trong bộ nhớ.
  }
}

function storageRemove(key: string): void {
  try {
    sessionStorage.removeItem(key);
  } catch {
    // Như trên.
  }
}

/** Số mili giây từ epoch của một mốc ISO đã lưu, hoặc `null` nếu thiếu/hỏng. */
function storedTime(key: string): number | null {
  const raw = storageRead(key);
  if (raw === null) {
    return null;
  }
  const time = Date.parse(raw);
  return Number.isFinite(time) ? time : null;
}

/**
 * Mốc `key` còn trong cửa sổ chống lặp tính từ `now` không. Mốc thiếu hoặc đã qua {@link AUTO_LOGIN_WINDOW_MS} là
 * cũ. Mốc ở tương lai quá {@link AUTO_LOGIN_WINDOW_MS} (đồng hồ máy chỉnh lùi) cũng là cũ và bị xóa, để không chặn
 * đăng nhập vô thời hạn; mốc ở tương lai gần vẫn tính là trong cửa sổ.
 */
function withinWindow(key: string, now: number): boolean {
  const at = storedTime(key);
  if (at === null) {
    return false;
  }
  const elapsed = now - at;
  if (elapsed < -AUTO_LOGIN_WINDOW_MS) {
    storageRemove(key);
    return false;
  }
  return elapsed < AUTO_LOGIN_WINDOW_MS;
}

/**
 * Đăng nhập Keycloak (authorization code + PKCE) bằng `angular-auth-oidc-client`. Token do thư viện giữ ở
 * `sessionStorage` của tab; service này không đọc, không ghi và không log token (chỉ `accessToken()` đưa cho
 * interceptor).
 *
 * Service sở hữu mọi điều hướng sau callback (`triggerAuthorizationResultEvent: true` tắt việc thư viện tự về `/` hay
 * `/unauthorized`). Callback thất bại (lệch đồng hồ, `iss` khác `authority`, CORS ở token endpoint…) đặt
 * `loginError`; khi đó và trong {@link AUTO_LOGIN_WINDOW_MS} kể từ lần tự động chuyển sang Keycloak trước, `login()`
 * không chuyển nữa, nếu không SSO sẽ đưa người dùng quay lại vô hạn.
 */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly oidc = inject(OidcSecurityService);
  private readonly router = inject(Router);
  private readonly document = inject(DOCUMENT);
  private readonly now = inject(NOW_MS);

  private readonly loginErrorState = signal(false);
  /**
   * Thời điểm trang này gọi `authorize()` và đang rời đi: các `login()` tiếp theo (nhiều guard cùng lượt) là không việc
   * gì. Hết {@link REDIRECT_WAIT_MS} mà trang vẫn còn thì `authorize()` đã lỗi âm thầm (không tải được well-known, CORS,
   * Keycloak sập): bỏ cờ, để vòng chống lặp xử lý.
   */
  private redirectingSince: number | null = null;
  private readonly redirectingState = signal(false);
  private readonly loggingOutState = signal(false);
  private readonly logoutFailedState = signal(false);
  private logoutTimer: ReturnType<typeof setTimeout> | null = null;
  /** Số thứ tự lần `logout()` đang tính: kết quả muộn của lần cũ không được đè trạng thái của lần mới. */
  private logoutAttempt = 0;
  private redirectTimer: ReturnType<typeof setTimeout> | null = null;
  /** Lần làm mới đang chạy (single-flight của {@link refreshSession}). */
  private refreshing: Promise<boolean> | null = null;

  readonly isAuthenticated: Signal<boolean> = computed(() => this.oidc.authenticated().isAuthenticated);

  /**
   * `true` khi đăng nhập vừa thất bại hoặc bị chặn vì nghi vòng lặp: giao diện hiện thông báo tĩnh tiếng Việt kèm
   * nút gọi `retryLogin()`, không tự chuyển sang Keycloak.
   */
  readonly loginError: Signal<boolean> = this.loginErrorState.asReadonly();

  /**
   * `true` từ lúc `login()` hay `retryLogin()` chuyển sang Keycloak tới khi trang rời đi (hoặc hết {@link REDIRECT_WAIT_MS}
   * mà vẫn còn đây). Trang 404 dùng để không nháy "Không tìm thấy trang" trong lúc guard đã chặn route và đang chuyển đi.
   */
  readonly redirectingToLogin: Signal<boolean> = this.redirectingState.asReadonly();

  /**
   * `true` từ lúc người dùng bấm đăng xuất tới khi trang rời đi (chuyển tới `end_session_endpoint`). Shell dùng để phân
   * biệt đăng xuất chủ động với mất phiên giữa chừng (refresh token bị từ chối, hết SSO, đăng xuất ở tab khác): chỉ
   * trường hợp sau mới hiện "Phiên đăng nhập đã kết thúc". Về `false` khi đăng xuất lỗi, hoặc trang chưa rời đi sau
   * {@link LOGOUT_WAIT_MS} (khi đó `logoutFailed` bật), để giao diện không kẹt.
   */
  readonly loggingOut: Signal<boolean> = this.loggingOutState.asReadonly();

  /** `true` khi đăng xuất không xong (cả hai đường thu hồi lỗi, hoặc trang không chuyển sau {@link LOGOUT_WAIT_MS}). */
  readonly logoutFailed: Signal<boolean> = this.logoutFailedState.asReadonly();

  /** Access token hiện tại (chuỗi rỗng nếu chưa đăng nhập). Chỉ `authTokenInterceptor` dùng. */
  accessToken(): Observable<string> {
    return this.oidc.getAccessToken();
  }

  /**
   * Chạy lúc khởi động: nếu URL là callback của Keycloak thì đổi `code` lấy token, rồi về `returnUrl` đã lưu lúc
   * `login`. Không bao giờ từ chối (ứng dụng vẫn dựng); không đợi điều hướng. Lần nạp là callback mà không đăng nhập
   * được thì đặt `loginError` và ghi mốc thất bại (theo tab), guard không được tự chuyển sang Keycloak nữa. Lỗi chỉ
   * ghi một dòng cố định, không kèm nội dung lỗi (URL callback có `code`).
   */
  async init(): Promise<void> {
    const callbackInUrl = isAuthCallbackUrl(this.document.location.href);
    let authenticated = false;
    // Mặc định coi là lỗi: chỉ kết quả của checkAuth mới đổi được.
    let reportedError = true;
    try {
      const result = await firstValueFrom(this.oidc.checkAuth());
      authenticated = result.isAuthenticated;
      reportedError = !authenticated && !!result.errorMessage;
    } catch {
      console.error('Không xác nhận được phiên đăng nhập; cần đăng nhập lại.');
    }
    const stored = storageRead(RETURN_URL_KEY);
    storageRemove(RETURN_URL_KEY);

    if (authenticated) {
      this.loginErrorState.set(false);
      // Không xóa AUTO_LOGIN_AT: đăng nhập xong mà lõi vẫn từ chối (401 bền vững) rồi gọi login() tự động thì phải bị
      // chặn trong cửa sổ; mốc tự hết hạn sau AUTO_LOGIN_WINDOW_MS. Chỉ logout() và retryLogin() (người dùng chủ động) xóa.
      storageRemove(LOGIN_FAILED_AT_KEY);
      if (stored !== null) {
        const target = cleanReturnUrl(stored);
        if (target !== '/') {
          void this.router.navigateByUrl(target, { replaceUrl: true }).catch(() => undefined);
        }
      }
      return;
    }

    if (callbackInUrl || reportedError) {
      this.loginErrorState.set(true);
      storageWrite(LOGIN_FAILED_AT_KEY, new Date(this.now()).toISOString());
      return;
    }
    // Nạp lại sau một callback thất bại gần đây: vẫn chưa cho tự chuyển sang Keycloak.
    if (withinWindow(LOGIN_FAILED_AT_KEY, this.now())) {
      this.loginErrorState.set(true);
    } else {
      storageRemove(LOGIN_FAILED_AT_KEY);
    }
  }

  /**
   * Làm mới token ngay (refresh token, `forceRefreshSession` của thư viện) cho interceptor 401. Nhiều lời gọi đồng
   * thời dùng chung **một** lần làm mới (thư viện còn tự chờ nếu lần làm mới định kỳ đang chạy). Trả `true` khi sau
   * đó vẫn còn đăng nhập; mọi lỗi (mạng, timeout, refresh token bị từ chối) là `false`, không ném và không đưa nội
   * dung lỗi (có thể chứa token) ra log. Vòng làm mới định kỳ của thư viện dừng hẳn sau lỗi mạng, nên đây cũng là
   * đường cứu khi token đã hết hạn mà không còn ai làm mới.
   */
  refreshSession(): Promise<boolean> {
    if (this.refreshing === null) {
      const attempt = firstValueFrom(defer(() => this.oidc.forceRefreshSession()))
        .then((result) => result.isAuthenticated)
        .catch(() => false)
        .finally(() => {
          this.refreshing = null;
        });
      this.refreshing = attempt;
    }
    return this.refreshing;
  }

  /**
   * Chuyển sang trang đăng nhập của Keycloak — chỉ cho lời gọi **tự động** (guard, interceptor 401); sau khi xong quay
   * về `returnUrl` (chỉ đường dẫn nội bộ, đã bỏ tham số callback). Trả `false` và không chuyển khi `loginError` đang
   * đặt hoặc lần tự động trước cách chưa tới {@link AUTO_LOGIN_WINDOW_MS} (nghi vòng lặp: đặt `loginError`). Mốc của
   * lần trước còn nguyên sau một callback thành công, nên một `login()` tự động ngay sau khi đăng nhập xong (lõi trả
   * 401 bền vững) bị chặn thay vì lặp vô hạn; đăng nhập lần đầu (chưa có mốc) và đăng nhập sau `logout()` luôn qua.
   *
   * Nút "Đăng nhập"/"Đăng nhập lại" do người dùng bấm phải gọi {@link retryLogin}, không gọi hàm này.
   */
  login(returnUrl?: string): boolean {
    // Đang đăng xuất: request 401 còn bay không được chạy đua với end_session bằng một lần đăng nhập mới.
    if (this.loggingOutState()) {
      return true;
    }
    const now = this.now();
    if (this.redirectingSince !== null) {
      if (now - this.redirectingSince < REDIRECT_WAIT_MS) {
        return true;
      }
      this.redirectingSince = null;
      this.setRedirecting(false);
    }
    if (this.loginErrorState()) {
      return false;
    }
    if (withinWindow(AUTO_LOGIN_AT_KEY, now)) {
      this.loginErrorState.set(true);
      return false;
    }
    this.startLogin(returnUrl);
    return true;
  }

  /**
   * Dành cho hành động của người dùng (nút "Đăng nhập"/"Đăng nhập lại", gồm cả nút trên trang báo `loginError`): bỏ trạng
   * thái lỗi và các mốc chống lặp rồi chuyển sang Keycloak, không bị cửa sổ 30 giây chặn.
   */
  retryLogin(returnUrl?: string): void {
    this.loginErrorState.set(false);
    storageRemove(LOGIN_FAILED_AT_KEY);
    storageRemove(AUTO_LOGIN_AT_KEY);
    this.redirectingSince = null;
    this.setRedirecting(false);
    this.startLogin(returnUrl);
  }

  /**
   * Đăng nhập lại để nâng mức xác thực (step-up, RFC 9470, ADR 0023): gửi `acr_values` và `max_age` mà lõi đòi tới Keycloak, rồi về
   * `returnUrl`. Dành cho cú bấm "Xác thực" của người dùng nên bỏ các mốc chống lặp như {@link retryLogin}.
   */
  stepUp(returnUrl: string, acrValues: string, maxAge: number): void {
    this.loginErrorState.set(false);
    storageRemove(LOGIN_FAILED_AT_KEY);
    storageRemove(AUTO_LOGIN_AT_KEY);
    this.redirectingSince = null;
    this.setRedirecting(false);
    this.startLogin(returnUrl, { acr_values: acrValues, max_age: String(maxAge) });
  }

  private startLogin(returnUrl: string | undefined, customParams?: Record<string, string>): void {
    const target = returnUrl === undefined ? '/' : cleanReturnUrl(returnUrl);
    if (target === '/') {
      storageRemove(RETURN_URL_KEY);
    } else {
      storageWrite(RETURN_URL_KEY, target);
    }
    storageWrite(AUTO_LOGIN_AT_KEY, new Date(this.now()).toISOString());
    this.redirectingSince = this.now();
    this.setRedirecting(true);
    // Hết hạn chờ mà trang vẫn còn (authorize lỗi âm thầm: Keycloak sập, CORS…) thì tắt cờ, trang 404 hiện lại bình thường.
    this.redirectTimer = setTimeout(() => this.setRedirecting(false), REDIRECT_WAIT_MS);
    try {
      if (customParams === undefined) {
        this.oidc.authorize();
      } else {
        this.oidc.authorize(undefined, { customParams });
      }
    } catch {
      console.error('Không chuyển được sang trang đăng nhập.');
      this.redirectingSince = null;
      this.setRedirecting(false);
      this.loginErrorState.set(true);
    }
  }

  /** Đặt cờ `redirectingToLogin`; luôn hủy hạn cũ (lần đặt mới tự đặt hạn của nó). */
  private setRedirecting(value: boolean): void {
    if (this.redirectTimer !== null) {
      clearTimeout(this.redirectTimer);
      this.redirectTimer = null;
    }
    this.redirectingState.set(value);
  }

  /**
   * Thu hồi refresh token và access token ở Keycloak, xóa token cục bộ rồi đăng xuất khỏi phiên SSO (chuyển hướng
   * tới `end_session_endpoint`, về `${origin}/`). Thư viện ném lỗi *trước khi* đăng xuất nếu thu hồi thất bại, nên ở
   * đây rơi về `logoff()` (vẫn đăng xuất SSO). Cuối cùng luôn `logoffLocal()` (lặp lại được): kể cả khi `logoff()`
   * chỉ trả `of(null)` vì máy chủ báo trạng thái đổi, không còn token cục bộ. Không bao giờ ném.
   *
   * Lưu ý: thu hồi ở Keycloak không vô hiệu hóa access token đã phát cho lõi (lõi kiểm JWT cục bộ), nó còn hiệu lực
   * tới hết hạn (≤ 330 giây: sống 300 giây cộng 30 giây lệch đồng hồ, ADR 0013).
   */
  async logout(): Promise<void> {
    // Bấm đôi (hay gọi lại khi đang chạy): bỏ qua, đang có một lần đăng xuất rồi.
    if (this.loggingOutState()) {
      return;
    }
    const attempt = (this.logoutAttempt += 1);
    this.clearLogoutTimer();
    this.logoutFailedState.set(false);
    this.loggingOutState.set(true);
    this.logoutTimer = setTimeout(() => this.giveUpLogout(attempt), LOGOUT_WAIT_MS);
    let failed = false;
    storageRemove(RETURN_URL_KEY);
    storageRemove(AUTO_LOGIN_AT_KEY);
    storageRemove(LOGIN_FAILED_AT_KEY);
    this.loginErrorState.set(false);
    try {
      await firstValueFrom(this.oidc.logoffAndRevokeTokens());
    } catch {
      console.error('Không thu hồi được token ở máy chủ đăng nhập; đăng xuất không thu hồi.');
      try {
        await firstValueFrom(this.oidc.logoff());
      } catch {
        // Đã có logoffLocal ở finally.
        failed = true;
      }
    } finally {
      this.oidc.logoffLocal();
    }
    if (failed) {
      this.giveUpLogout(attempt);
    }
  }

  private clearLogoutTimer(): void {
    if (this.logoutTimer !== null) {
      clearTimeout(this.logoutTimer);
      this.logoutTimer = null;
    }
  }

  /** Đăng xuất không xong: thoát trạng thái "đang đăng xuất" để giao diện cho thử lại. */
  private giveUpLogout(attempt: number): void {
    if (attempt !== this.logoutAttempt) {
      return; // kết quả muộn của lần đăng xuất cũ
    }
    this.clearLogoutTimer();
    this.loggingOutState.set(false);
    this.logoutFailedState.set(true);
  }
}
