import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from './auth.service';

/** Trang báo lỗi đăng nhập (ngoài shell, ngoài mọi guard). */
export const LOGIN_ERROR_PATH = '/dang-nhap-loi';

/**
 * Chưa đăng nhập thì chuyển sang Keycloak (nhớ đường dẫn đang vào để quay về) và chặn route. Nếu `login()` từ chối
 * (đăng nhập vừa lỗi hay nghi vòng lặp) thì dẫn tới trang lỗi đăng nhập thay vì để màn hình trắng.
 */
export const authGuard: CanActivateFn = (_route, state) => {
  const auth = inject(AuthService);
  if (auth.isAuthenticated()) {
    return true;
  }
  return auth.login(state.url) ? false : inject(Router).createUrlTree([LOGIN_ERROR_PATH]);
};
