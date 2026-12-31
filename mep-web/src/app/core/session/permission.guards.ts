import { inject } from '@angular/core';
import { CanMatchFn, Router, UrlTree } from '@angular/router';
import { LOGIN_ERROR_PATH } from '../auth/auth.guard';
import { AuthService } from '../auth/auth.service';
import { SessionStore } from './session.store';

/** Trang báo thiếu quyền (route khai ở `app.routes.ts`, trang `ForbiddenPage`). */
export const FORBIDDEN_PATH = '/khong-co-quyen';

/**
 * Cho route khớp khi người dùng có một trong các quyền `codes`, không thì chuyển sang `/khong-co-quyen`. Chờ phiên (`/api/me`) tải
 * xong trước khi quyết định, không xét trên tập quyền rỗng; phiên lỗi coi như không có quyền.
 *
 * Chưa đăng nhập thì không gọi `/api/me` (sẽ 401 rồi ra "không có quyền" và `returnUrl` thành `/khong-co-quyen`):
 * chuyển sang Keycloak với đích là URL của lần điều hướng đang chạy và không cho route khớp. `canMatch` chạy trước
 * `canActivate` của route cha nên không thể trông chờ `authGuard` ở đây. Nếu `login()` từ chối thì trả `UrlTree` tới
 * `/dang-nhap-loi`.
 */
export function requirePermission(...codes: readonly string[]): CanMatchFn {
  return () => decide((store) => codes.some((code) => store.can(code)));
}

/** Như `requirePermission`, cho trang mà lõi đòi quyền giao ở toàn doanh nghiệp (sổ cái). */
export function requirePermissionEverywhere(code: string): CanMatchFn {
  return () => decide((store) => store.canEverywhere(code));
}

/**
 * Như `requirePermission`, cho người có ít nhất một quyền của module (`sales` khớp `sales.*`). `alsoWith`: quyền của module khác mà
 * cũng mở được một trang ở đây, như chiết khấu tối đa (`sales.setting`) nằm ở trang cài đặt của phân hệ Quản trị.
 */
export function requireModule(module: string, alsoWith: readonly string[] = []): CanMatchFn {
  return () => decide((store) => store.canAnyInModule(module) || alsoWith.some((code) => store.can(code)));
}

async function decide(allowed: (store: InstanceType<typeof SessionStore>) => boolean): Promise<boolean | UrlTree> {
  // inject() chỉ gọi được trước điểm await đầu tiên.
  const store = inject(SessionStore);
  const router = inject(Router);
  const auth = inject(AuthService);
  if (!auth.isAuthenticated()) {
    const navigation = router.currentNavigation();
    const target = navigation?.extractedUrl ?? navigation?.initialUrl;
    // login() từ chối (lỗi đăng nhập, nghi vòng lặp) thì dẫn tới trang lỗi thay vì để route rơi xuống `**` hay trắng.
    return auth.login(target === undefined ? '/' : router.serializeUrl(target))
      ? false
      : router.createUrlTree([LOGIN_ERROR_PATH]);
  }
  await store.ensureLoaded();
  return allowed(store) ? true : router.createUrlTree([FORBIDDEN_PATH]);
}
