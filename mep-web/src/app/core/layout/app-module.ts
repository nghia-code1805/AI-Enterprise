import { InjectionToken } from '@angular/core';

/** Một phân hệ nghiệp vụ (một trong 11 module của lõi) trong menu và route của giao diện. */
export interface MepModuleInfo {
  /** Mã module của lõi: đường dẫn `/<code>`, tiền tố mã quyền `<code>.` và tên thư mục `features/<code>`. */
  readonly code: string;
  /** Nhãn tiếng Việt ở menu và breadcrumb. */
  readonly label: string;
  /** Lớp biểu tượng primeicons (`pi pi-*`). */
  readonly icon: string;
  /** Giai đoạn làm chức năng của phân hệ (0–5); trang giữ chỗ ghi "GĐ n". */
  readonly phase: number;
}

/** Danh mục phân hệ cho shell; `app.config.ts` cấp từ `app.modules.ts` (core không import gốc ứng dụng). */
export const APP_MODULES = new InjectionToken<readonly MepModuleInfo[]>('APP_MODULES');
