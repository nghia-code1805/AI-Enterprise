import { InjectionToken } from '@angular/core';

/** Một trang của phân hệ có mặt ở menu. */
export interface MepModulePage {
  /** Đường dẫn dưới `/<code>/`. */
  readonly path: string;
  readonly label: string;
  /** Mã quyền để thấy mục này; route của trang khai cùng mã ở `requirePermission`. */
  readonly permission: string;
}

/** Một phân hệ nghiệp vụ (một trong 12 module của lõi) trong menu và route của giao diện. */
export interface MepModuleInfo {
  /** Mã module của lõi: đường dẫn `/<code>`, tiền tố mã quyền `<code>.` và tên thư mục `features/<code>`. */
  readonly code: string;
  /** Nhãn tiếng Việt ở menu và breadcrumb. */
  readonly label: string;
  /** Lớp biểu tượng primeicons (`pi pi-*`). */
  readonly icon: string;
  /** Giai đoạn làm chức năng của phân hệ (0–5); trang giữ chỗ ghi "GĐ n". */
  readonly phase: number;
  /** Các trang đã làm; phân hệ chưa có trang nào thì menu dẫn tới trang giữ chỗ. */
  readonly pages?: readonly MepModulePage[];
}

/** Danh mục phân hệ cho shell; `app.config.ts` cấp từ `app.modules.ts` (core không import gốc ứng dụng). */
export const APP_MODULES = new InjectionToken<readonly MepModuleInfo[]>('APP_MODULES');
