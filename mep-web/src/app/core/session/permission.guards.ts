import { inject } from '@angular/core';
import { CanMatchFn, Router, UrlTree } from '@angular/router';
import { SessionStore } from './session.store';

/** Trang báo thiếu quyền (route do Task 13 dựng). */
export const FORBIDDEN_PATH = '/khong-co-quyen';

/**
 * Cho route khớp khi người dùng có quyền `code`, không thì chuyển sang `/khong-co-quyen`. Chờ phiên (`/api/me`) tải
 * xong trước khi quyết định, không xét trên tập quyền rỗng; phiên lỗi coi như không có quyền.
 */
export function requirePermission(code: string): CanMatchFn {
  return () => decide((store) => store.can(code));
}

/** Như `requirePermission`, cho người có ít nhất một quyền của module (`sales` khớp `sales.*`). */
export function requireModule(module: string): CanMatchFn {
  return () => decide((store) => store.canAnyInModule(module));
}

async function decide(allowed: (store: InstanceType<typeof SessionStore>) => boolean): Promise<boolean | UrlTree> {
  // inject() chỉ gọi được trước điểm await đầu tiên.
  const store = inject(SessionStore);
  const router = inject(Router);
  await store.ensureLoaded();
  return allowed(store) ? true : router.createUrlTree([FORBIDDEN_PATH]);
}
