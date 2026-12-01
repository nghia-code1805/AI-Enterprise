/**
 * Chỉ dùng trong spec của `shared/ui`: PrimeNG 22 kiểm khóa giấy phép lúc khởi động và, khi chưa có khóa, ghi
 * `console.warn('[PrimeUI] …')` rồi chèn biểu ngữ "Invalid PrimeUI License" vào `document.body`. Test đơn vị không
 * kiểm biểu ngữ đó và không cần log của nó, nên chặn đúng các dòng cảnh báo của PrimeUI (mọi cảnh báo khác vẫn ra) và
 * gỡ biểu ngữ khi dọn. Không gỡ hay tắt cơ chế giấy phép của thư viện: chỉ che nhiễu ở môi trường test.
 *
 * Không dùng API của Vitest để file này vẫn biên dịch trong bản app (`tsconfig.app.json` không nạp kiểu của Vitest).
 *
 * @returns hàm khôi phục `console.warn` và gỡ biểu ngữ.
 */
export function quietPrimeLicense(): () => void {
  const original = console.warn;
  console.warn = (...args: unknown[]): void => {
    if (typeof args[0] === 'string' && args[0].startsWith('[PrimeUI]')) {
      return;
    }
    original.apply(console, args);
  };
  return () => {
    console.warn = original;
    document.getElementById('p-license-host')?.remove();
  };
}

/** Id của biểu ngữ giấy phép PrimeNG (nằm trong shadow DOM đóng, nên chỉ kiểm được sự hiện diện của phần tử host). */
export const PRIME_LICENSE_BANNER_ID = 'p-license-host';
