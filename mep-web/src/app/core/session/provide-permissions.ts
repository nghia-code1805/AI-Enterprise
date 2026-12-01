import { inject, Provider } from '@angular/core';
import { PERMISSIONS } from '@shared/permissions';
import { SessionStore } from './session.store';

/** Cấp token `PERMISSIONS` (cho `*mepCan` ở `shared`) bằng tập quyền của `SessionStore`. */
export function providePermissions(): Provider {
  return { provide: PERMISSIONS, useFactory: () => inject(SessionStore).permissions };
}
