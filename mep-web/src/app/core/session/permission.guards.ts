import { inject } from '@angular/core';
import { CanMatchFn, Router, UrlTree } from '@angular/router';
import { AuthService } from '../auth/auth.service';
import { SessionStore } from './session.store';

/** Trang báo thiếu quyền (route do Task 13 dựng). */
export const FORBIDDEN_PATH = '/khong-co-quyen';

/**
 * Cho route khớp khi người dùng có quyền `code`, không thì chuyển sang `/khong-co-quyen`. Chờ phiên (`/api/me`) tải
 * xong trước khi quyết định, không xét trên tập quyền rỗng; phiên lỗi coi như không có quyền.
 *
 * Chưa đăng nhập thì không gọi `/api/me` (sẽ 401 rồi ra "không có quyền" và `returnUrl` thành `/khong-co-quyen`):
 * chuyển sang Keycloak với đích là URL của lần điều hướng đang chạy và không cho route khớp. `canMatch` chạy trước
 * `canActivate` của route cha nên không thể trông chờ `authGuard` ở đây.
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
  const auth = inject(AuthService);
  if (!auth.isAuthenticated()) {
    const navigation = router.currentNavigation();
    const target = navigation?.extractedUrl ?? navigation?.initialUrl;
    auth.login(target === undefined ? '/' : router.serializeUrl(target));
    return false;
  }
  await store.ensureLoaded();
  return allowed(store) ? true : router.createUrlTree([FORBIDDEN_PATH]);
}
