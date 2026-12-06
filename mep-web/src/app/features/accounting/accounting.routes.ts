import { Routes } from '@angular/router';
import { AccountingHome } from './accounting-home';

/** Route con của phân hệ Kế toán (nạp lazy từ `app.routes.ts`). */
export const ACCOUNTING_ROUTES: Routes = [{ path: '', component: AccountingHome }];
