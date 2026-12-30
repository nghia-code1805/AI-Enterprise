import type { VatCategory } from '@api/generated';

/** Tên của các loại thuế giá trị gia tăng; thuế suất do lõi tra theo ngày chứng từ. */
export const VAT_CATEGORY: Readonly<Record<VatCategory, string>> = {
  STANDARD: 'Thuế suất phổ thông',
  REDUCED: 'Thuế suất giảm',
  ZERO: 'Thuế suất 0%',
  EXEMPT: 'Không chịu thuế',
  NOT_DECLARED: 'Không kê khai, không tính thuế',
};
