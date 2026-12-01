/**
 * `url` có phải là một request tới API của lõi (nơi duy nhất được nhận access token) không.
 *
 * So `origin` (giao thức, host, cổng) của URL đã phân giải với `apiBaseUrl`, và `pathname` bắt đầu `/api/`. URL được
 * phân giải bằng chính bộ phân tích của trình duyệt (`new URL`), cùng bộ mà `fetch` dùng, nên các mẹo như
 * `http://localhost:8180@evil.test/…`, `//evil.test/…`, `\`, chữ hoa, `..` và `%2e%2e` đều bị chuẩn hóa trước khi so.
 * Đóng theo mặc định: `apiBaseUrl` hoặc `url` không phân tích được thì trả `false`.
 */
export function isCoreApiUrl(url: string, apiBaseUrl: string): boolean {
  try {
    const base = new URL(apiBaseUrl);
    const target = new URL(url, document.baseURI);
    return target.origin === base.origin && target.pathname.startsWith('/api/');
  } catch {
    return false;
  }
}
