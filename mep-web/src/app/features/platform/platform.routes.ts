import { Routes } from '@angular/router';
import { PlatformHome } from './platform-home';

/** Route con của phân hệ Quản trị hệ thống (nạp lazy từ `app.routes.ts`). */
export const PLATFORM_ROUTES: Routes = [{ path: '', component: PlatformHome }];
