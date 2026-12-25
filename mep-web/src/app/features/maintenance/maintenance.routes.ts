import { Routes } from '@angular/router';
import { MaintenanceHome } from './maintenance-home';

/** Route con của phân hệ Bảo trì (nạp lazy từ `app.routes.ts`). */
export const MAINTENANCE_ROUTES: Routes = [{ path: '', component: MaintenanceHome }];
