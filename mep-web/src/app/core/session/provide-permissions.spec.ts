import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { API_BASE_URL } from '@api/api-base-url';
import { PERMISSIONS } from '@shared/permissions';
import { providePermissions } from './provide-permissions';
import { SessionStore } from './session.store';

describe('providePermissions', () => {
  it('cấp PERMISSIONS bằng chính tập quyền của SessionStore (cùng một Signal, cập nhật theo phiên)', async () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: API_BASE_URL, useValue: 'http://localhost:8180' },
        providePermissions(),
      ],
    });
    const permissions = TestBed.inject(PERMISSIONS);
    const store = TestBed.inject(SessionStore);
    expect(permissions).toBe(store.permissions);
    expect(permissions().size).toBe(0);

    const done = store.load();
    TestBed.inject(HttpTestingController)
      .expectOne('http://localhost:8180/api/me')
      .flush({
        kind: 'USER',
        name: 'sales.a',
        displayName: null,
        userId: '0193a000-0000-7000-8000-0000000000a1',
        tenantId: '0193a000-0000-7000-8000-00000000000a',
        permissions: ['sales.order:read'],
        grants: [{ permission: 'sales.order:read', orgUnitId: null }],
      });
    await done;
    expect(permissions().has('sales.order:read')).toBe(true);
  });
});
