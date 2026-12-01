import { InjectionToken, Provider } from '@angular/core';
import { API_BASE_URL } from '@api/api-base-url';

/** Cấu hình chạy của giao diện, đọc từ `/config.json` lúc khởi động (mỗi môi trường một file, không build lại). */
export interface AppConfig {
  /** Gốc của lõi, ví dụ `http://localhost:8180` (tuyệt đối, không có `/` cuối). */
  apiBaseUrl: string;
  oidc: {
    /** Issuer của realm Keycloak, ví dụ `http://localhost:8280/realms/mep` (tuyệt đối, không có `/` cuối). */
    authority: string;
    /** Client công khai của giao diện (`mep-web`). */
    clientId: string;
    /** Các scope cách nhau dấu cách; phải có `openid`, không bao giờ có `offline_access`. */
    scope: string;
  };
  /**
   * Khóa giấy phép PrimeUI (PrimeNG 22), tùy chọn. Không có thì PrimeNG vẫn chạy nhưng cảnh báo ở console và hiện
   * biểu ngữ "Invalid PrimeUI License". `public/config.json` mặc định không có trường này: người vận hành điền ở
   * từng môi trường. Không bao giờ ghi khóa vào mã nguồn hay log.
   */
  primeLicenseKey?: string;
}

export const APP_CONFIG = new InjectionToken<AppConfig>('APP_CONFIG');

/** Cấp `APP_CONFIG` và `API_BASE_URL` (cho `ApiClient` và interceptor) từ cùng một cấu hình đã kiểm. */
export function provideAppConfig(config: AppConfig): Provider[] {
  return [
    { provide: APP_CONFIG, useValue: config },
    { provide: API_BASE_URL, useValue: config.apiBaseUrl },
  ];
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

/** URL tuyệt đối http(s), không `/` cuối, không userinfo, query hay fragment; trả `null` nếu đạt, lý do nếu không. */
function urlProblem(value: string): string | null {
  let url: URL;
  try {
    url = new URL(value);
  } catch {
    return 'phải là URL tuyệt đối (http hoặc https)';
  }
  if (url.protocol !== 'http:' && url.protocol !== 'https:') {
    return 'phải dùng http hoặc https';
  }
  if (value.endsWith('/')) {
    return 'không được có dấu "/" ở cuối';
  }
  if (url.username !== '' || url.password !== '' || value.includes('@')) {
    return 'không được chứa tên người dùng hay mật khẩu';
  }
  if (url.search !== '' || url.hash !== '' || value.includes('?') || value.includes('#')) {
    return 'không được có query hay fragment';
  }
  return null;
}

function requireString(source: Record<string, unknown>, key: string, label: string): string {
  const value = source[key];
  if (typeof value !== 'string' || value.trim() === '') {
    throw new Error(`Cấu hình chạy sai: thiếu hoặc rỗng ${label}.`);
  }
  if (value !== value.trim()) {
    // `new URL(' http://x')` âm thầm cắt khoảng trắng; `' mep-web'` thì thành clientId khác với realm.
    throw new Error(`Cấu hình chạy sai: ${label} không được có khoảng trắng ở đầu hoặc cuối.`);
  }
  return value;
}

function requireUrl(source: Record<string, unknown>, key: string, label: string): string {
  const value = requireString(source, key, label);
  const problem = urlProblem(value);
  if (problem !== null) {
    throw new Error(`Cấu hình chạy sai: ${label} ${problem}.`);
  }
  return value;
}

/** Kiểm `scope` của OIDC: có `openid`, không có `offline_access` (ADR 0018, quyết định 3). */
export function assertValidScope(scope: string): void {
  const scopes = scope.split(/\s+/).filter((item) => item !== '');
  if (!scopes.includes('openid')) {
    throw new Error('Cấu hình chạy sai: oidc.scope phải có "openid".');
  }
  if (scopes.includes('offline_access')) {
    throw new Error('Cấu hình chạy sai: oidc.scope không được có "offline_access".');
  }
}

/**
 * Kiểm một giá trị lấy từ JSON và dựng `AppConfig` mới chỉ với các khóa đã biết (khóa lạ bị bỏ, để một
 * `config.json` bị sửa không đưa được tùy chọn nào xuống thư viện OIDC). Sai thì ném `Error` tiếng Việt.
 */
export function parseAppConfig(raw: unknown): AppConfig {
  if (!isRecord(raw)) {
    throw new Error('Cấu hình chạy sai: nội dung phải là một đối tượng JSON.');
  }
  const apiBaseUrl = requireUrl(raw, 'apiBaseUrl', 'apiBaseUrl');
  if (new URL(apiBaseUrl).pathname !== '/') {
    // `isCoreApiUrl` chỉ so origin và `/api/` ở gốc: lõi đặt dưới tiền tố đường dẫn thì token không bao giờ được gắn.
    throw new Error('Cấu hình chạy sai: apiBaseUrl chỉ gồm origin, không được có đường dẫn.');
  }
  const oidc = raw['oidc'];
  if (!isRecord(oidc)) {
    throw new Error('Cấu hình chạy sai: thiếu phần oidc.');
  }
  const authority = requireUrl(oidc, 'authority', 'oidc.authority');
  const clientId = requireString(oidc, 'clientId', 'oidc.clientId');
  const scope = requireString(oidc, 'scope', 'oidc.scope');
  assertValidScope(scope);
  const config: AppConfig = { apiBaseUrl, oidc: { authority, clientId, scope } };
  if (raw['primeLicenseKey'] !== undefined) {
    // Thông điệp chỉ nêu tên trường, không bao giờ chép giá trị (khóa giấy phép không được lọt vào log hay màn hình lỗi).
    const key = raw['primeLicenseKey'];
    if (typeof key !== 'string' || key.trim() === '') {
      throw new Error('Cấu hình chạy sai: primeLicenseKey nếu có phải là chuỗi không rỗng.');
    }
    if (key !== key.trim()) {
      throw new Error('Cấu hình chạy sai: primeLicenseKey không được có khoảng trắng ở đầu hoặc cuối.');
    }
    config.primeLicenseKey = key;
  }
  return config;
}

/**
 * Đọc `/config.local.json` (tùy chọn, chỉ dành cho máy dev: file không được commit). Bất kỳ sự cố nào (404, lỗi mạng,
 * thân không phải JSON object, kể cả máy chủ SPA trả `index.html` mã 200) đều bỏ qua âm thầm: không ném, không log
 * nội dung. Chỉ lấy đúng trường `primeLicenseKey`; `apiBaseUrl`, `oidc` và mọi trường khác bị bỏ để một file đặt nhầm
 * hay bị tráo ở máy chủ tĩnh không đổi được nơi gửi token hay cấu hình đăng nhập.
 */
async function loadLocalOverrides(fetchFn: typeof fetch): Promise<{ primeLicenseKey?: unknown }> {
  try {
    const response = await fetchFn('/config.local.json', {
      cache: 'no-store',
      headers: { Accept: 'application/json' },
    });
    if (!response.ok) {
      return {};
    }
    const raw: unknown = await response.json();
    return isRecord(raw) && 'primeLicenseKey' in raw ? { primeLicenseKey: raw['primeLicenseKey'] } : {};
  } catch {
    return {};
  }
}

/**
 * Tải `/config.json` (không dùng cache của trình duyệt) rồi `/config.local.json` tùy chọn (chỉ khóa PrimeUI, khóa
 * cục bộ thắng khóa của `config.json`). Mọi lỗi của `config.json` (mạng, mã HTTP khác 2xx, không phải JSON, sai nội
 * dung) thành `Error` tiếng Việt cố định; không đưa thân phản hồi hay thông điệp gốc vào lỗi. File cục bộ chỉ gây lỗi
 * khi nó có `primeLicenseKey` sai kiểu.
 */
export async function loadAppConfig(fetchFn: typeof fetch = fetch): Promise<AppConfig> {
  let response: Response;
  try {
    response = await fetchFn('/config.json', { cache: 'no-store', headers: { Accept: 'application/json' } });
  } catch {
    throw new Error('Không tải được cấu hình chạy (config.json): lỗi kết nối.');
  }
  if (!response.ok) {
    throw new Error(`Không tải được cấu hình chạy (config.json): máy chủ trả mã ${response.status}.`);
  }
  let raw: unknown;
  try {
    raw = await response.json();
  } catch {
    throw new Error('Cấu hình chạy (config.json) không phải JSON hợp lệ.');
  }
  if (!isRecord(raw)) {
    return parseAppConfig(raw);
  }
  return parseAppConfig({ ...raw, ...(await loadLocalOverrides(fetchFn)) });
}
