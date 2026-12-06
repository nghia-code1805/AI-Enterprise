import { Routes } from '@angular/router';

/**
 * Route chỉ có ở bản dev và bản test: `/dev/showcase` (thư viện thành phần `mep-ui`). Ngoài shell, không cần đăng nhập.
 * Bản production thay file này bằng `dev-routes.prod.ts` (mảng rỗng) qua `fileReplacements` ở `angular.json`; không
 * còn tham chiếu nào tới showcase nên bundler không đưa nó vào gói, và `npm run check:dist` đỏ nếu dấu vết còn sót.
 */
export const DEV_ROUTES: Routes = [
  { path: 'dev/showcase', loadComponent: () => import('./showcase/showcase-page').then((m) => m.ShowcasePage) },
];
