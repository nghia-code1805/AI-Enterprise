import { Routes } from '@angular/router';
import { authGuard, LOGIN_ERROR_PATH } from './core/auth/auth.guard';
import { pagePermissions } from './core/layout/app-module';
import { ForbiddenPage } from './core/layout/forbidden-page';
import { LoginErrorPage } from './core/layout/login-error-page';
import { NotFoundPage } from './core/layout/not-found-page';
import { Shell } from './core/layout/shell';
import { FORBIDDEN_PATH, requireModule, requirePermission } from './core/session/permission.guards';
import { DEV_ROUTES } from './dev/dev-routes';
import { MODULE_CATALOG, ModuleCode } from './app.modules';

/**
 * Nạp lazy từng phân hệ: mỗi `import()` là một chunk riêng. Phải viết tường minh (esbuild không gói được đường dẫn
 * ghép chuỗi); `Record<ModuleCode, …>` buộc thêm mục ở `app.modules.ts` thì phải thêm cả dòng ở đây.
 */
const FEATURES: Record<ModuleCode, () => Promise<Routes>> = {
  platform: () => import('./features/platform/platform.routes').then((m) => m.PLATFORM_ROUTES),
  masterdata: () => import('./features/masterdata/masterdata.routes').then((m) => m.MASTERDATA_ROUTES),
  accounting: () => import('./features/accounting/accounting.routes').then((m) => m.ACCOUNTING_ROUTES),
  finance: () => import('./features/finance/finance.routes').then((m) => m.FINANCE_ROUTES),
  sales: () => import('./features/sales/sales.routes').then((m) => m.SALES_ROUTES),
  purchasing: () => import('./features/purchasing/purchasing.routes').then((m) => m.PURCHASING_ROUTES),
  inventory: () => import('./features/inventory/inventory.routes').then((m) => m.INVENTORY_ROUTES),
  manufacturing: () => import('./features/manufacturing/manufacturing.routes').then((m) => m.MANUFACTURING_ROUTES),
  quality: () => import('./features/quality/quality.routes').then((m) => m.QUALITY_ROUTES),
  hr: () => import('./features/hr/hr.routes').then((m) => m.HR_ROUTES),
  reporting: () => import('./features/reporting/reporting.routes').then((m) => m.REPORTING_ROUTES),
  maintenance: () => import('./features/maintenance/maintenance.routes').then((m) => m.MAINTENANCE_ROUTES),
};

/**
 * Cây route. Thứ tự có ý nghĩa: trang lỗi đăng nhập và `DEV_ROUTES` đứng ngoài shell (không cần đăng nhập), shell
 * có `authGuard`, `**` luôn cuối. Không route nào được dùng tên query của callback đăng nhập (`code`, `state`,
 * `session_state`, `iss`, `error`, `error_description`).
 */
export const routes: Routes = [
  { path: LOGIN_ERROR_PATH.slice(1), component: LoginErrorPage },
  ...DEV_ROUTES,
  {
    path: '',
    component: Shell,
    canActivate: [authGuard],
    data: { breadcrumb: 'Trang chủ' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./features/home/home-page').then((m) => m.HomePage),
      },
      {
        path: 'approvals',
        data: { breadcrumb: 'Chờ duyệt' },
        loadComponent: () => import('./features/home/approvals-page').then((m) => m.ApprovalsPage),
      },
      {
        path: 'imports',
        canMatch: [requirePermission('platform.import-batch:read')],
        data: { breadcrumb: 'Nhập từ tệp' },
        loadChildren: () => import('./features/imports/imports.routes').then((m) => m.IMPORT_ROUTES),
      },
      { path: FORBIDDEN_PATH.slice(1), component: ForbiddenPage, data: { breadcrumb: 'Không có quyền' } },
      ...MODULE_CATALOG.map((item) => ({
        path: item.code,
        canMatch: [requireModule(item.code, pagePermissions(item))],
        loadChildren: FEATURES[item.code],
        data: { menu: item.code, breadcrumb: item.label },
      })),
    ],
  },
  { path: '**', component: NotFoundPage },
];
