import { Routes } from '@angular/router';
import { InventoryHome } from './inventory-home';

/** Route con của phân hệ Kho (nạp lazy từ `app.routes.ts`). */
export const INVENTORY_ROUTES: Routes = [{ path: '', component: InventoryHome }];
