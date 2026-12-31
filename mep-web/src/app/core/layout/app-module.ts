import { InjectionToken } from '@angular/core';

/** Một trang của phân hệ có mặt ở menu. */
export interface MepModulePage {
  /** Đường dẫn dưới `/<code>/`. */
  readonly path: string;
  readonly label: string;
  /** Mã quyền để thấy mục này, nhiều mã là có một mã nào cũng được; route của trang khai cùng các mã ở `requirePermission`. */
  readonly permission: string | readonly string[];
  /** Lõi đòi quyền này giao ở toàn doanh nghiệp: người chỉ giữ nó ở một đơn vị thì không thấy trang. */
  readonly wholeTenant?: boolean;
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
  /** Mọi trang của phân hệ đã làm: không mở được trang nào thì phân hệ không hiện ở menu (chưa làm xong thì vẫn hiện trang giữ chỗ). */
  readonly complete?: boolean;
}

/** Các mã quyền mở được ít nhất một trang của phân hệ. */
export const pagePermissions = (item: MepModuleInfo): string[] => (item.pages ?? []).flatMap((page) => page.permission);

/** Danh mục phân hệ cho shell; `app.config.ts` cấp từ `app.modules.ts` (core không import gốc ứng dụng). */
export const APP_MODULES = new InjectionToken<readonly MepModuleInfo[]>('APP_MODULES');
