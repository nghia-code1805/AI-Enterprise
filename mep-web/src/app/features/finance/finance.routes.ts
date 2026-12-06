import { Routes } from '@angular/router';
import { FinanceHome } from './finance-home';

/** Route con của phân hệ Tài chính (nạp lazy từ `app.routes.ts`). */
export const FINANCE_ROUTES: Routes = [{ path: '', component: FinanceHome }];
