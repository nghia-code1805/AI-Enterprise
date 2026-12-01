/** Kết quả dựng chữ cho một ô hiển thị: chữ, có lỗi định dạng không, có âm không. */
export interface RenderedValue {
  readonly text: string;
  readonly invalid: boolean;
  readonly negative: boolean;
}

/** Chữ thay cho giá trị không dùng được (ngắn, không lộ giá trị gốc). */
export const INVALID_PLACEHOLDER = '—';

const EMPTY: RenderedValue = { text: '', invalid: false, negative: false };
const INVALID: RenderedValue = { text: INVALID_PLACEHOLDER, invalid: true, negative: false };

/**
 * Dựng chữ cho ô tiền, số lượng, ngày. `null`, `undefined` và `''` là "chưa có giá trị": không hiện gì, không phải
 * lỗi (như các pipe ở `shared/format`). Chuỗi sai làm hàm định dạng ném lỗi; ô hiển thị thì bắt lỗi đó và hiện `—`,
 * để một giá trị sai không làm hỏng cả trang (người dùng thấy ngay chỗ sai, nhật ký có một dòng `console.error`
 * không chép giá trị gốc).
 *
 * Số âm xét theo chữ **đã làm tròn**: `-0.4` làm tròn VND thành `0` nên không phải số âm.
 */
export function renderFormatted(value: string | null | undefined, format: (value: string) => string): RenderedValue {
  if (value === null || value === undefined || value === '') {
    return EMPTY;
  }
  try {
    const text = format(value);
    return { text, invalid: false, negative: text.startsWith('-') };
  } catch {
    return INVALID;
  }
}
