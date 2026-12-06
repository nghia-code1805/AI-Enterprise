import { Routes } from '@angular/router';
import { SalesHome } from './sales-home';

/** Route con của phân hệ Bán hàng (nạp lazy từ `app.routes.ts`). */
export const SALES_ROUTES: Routes = [{ path: '', component: SalesHome }];
