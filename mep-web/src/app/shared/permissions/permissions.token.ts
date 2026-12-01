import { InjectionToken, Signal } from '@angular/core';

/**
 * Tập mã quyền của người dùng hiện tại, dạng Signal để giao diện cập nhật khi phiên đổi. `shared` không import
 * `core`, nên `core` cấp token này (`providePermissions()` ở `core/session`). Không có giá trị mặc định: thiếu
 * provider là lỗi lúc inject, không bao giờ mặc định cho phép.
 */
export const PERMISSIONS = new InjectionToken<Signal<ReadonlySet<string>>>('PERMISSIONS');
