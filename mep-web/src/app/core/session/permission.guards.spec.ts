import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Route, Router, UrlSegment, UrlTree } from '@angular/router';
import { provideRouter } from '@angular/router';
import { requireModule, requirePermission } from './permission.guards';
import { SessionStore } from './session.store';

type Status = 'idle' | 'loading' | 'ready' | 'error';

/** Kho giả: `ensureLoaded()` chuyển trạng thái idle → ready sau khi được gọi, như kho thật. */
function fakeStore(initial: Status, codes: string[]) {
  const status = signal<Status>(initial);
  const permissions = signal<ReadonlySet<string>>(new Set<string>());
  let release: () => void = () => undefined;
  const ensureLoaded = vi.fn((): Promise<void> => {
    if (status() === 'ready') {
      return Promise.resolve();
    }
    return new Promise<void>((resolve) => {
      release = () => {
        permissions.set(new Set(codes));
        status.set('ready');
        resolve();
      };
    });
  });
  return {
    status,
    permissions,
    ensureLoaded,
    release: () => release(),
    can: (code: string) => permissions().has(code),
    canAnyInModule: (module: string) => [...permissions()].some((c) => c.startsWith(`${module}.`)),
  };
}

describe('permission guards', () => {
  let store: ReturnType<typeof fakeStore>;

  function setup(initial: Status, codes: string[]): void {
    store = fakeStore(initial, codes);
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: SessionStore, useValue: store }] });
  }

  const route = {} as Route;
  const segments: UrlSegment[] = [];

  function run(guard: ReturnType<typeof requirePermission>): Promise<boolean | UrlTree> {
    return TestBed.runInInjectionContext(() => guard(route, segments, {} as never) as Promise<boolean | UrlTree>);
  }

  function expectDenied(result: boolean | UrlTree): void {
    expect(result).toBeInstanceOf(UrlTree);
    expect(TestBed.inject(Router).serializeUrl(result as UrlTree)).toBe('/khong-co-quyen');
  }

  it('requirePermission: có quyền thì cho qua', async () => {
    setup('ready', []);
    store.permissions.set(new Set(['sales.order:read']));
    await expect(run(requirePermission('sales.order:read'))).resolves.toBe(true);
    expect(store.ensureLoaded).toHaveBeenCalledTimes(1);
  });

  it('requirePermission: thiếu quyền thì chuyển sang /khong-co-quyen', async () => {
    setup('ready', []);
    store.permissions.set(new Set(['sales.order:read']));
    expectDenied(await run(requirePermission('sales.order:approve')));
  });

  it('requireModule: có quyền nào trong module thì qua, không thì /khong-co-quyen', async () => {
    setup('ready', []);
    store.permissions.set(new Set(['sales.order:read']));
    await expect(run(requireModule('sales'))).resolves.toBe(true);
    expectDenied(await run(requireModule('sal')));
    expectDenied(await run(requireModule('accounting')));
  });

  it('chờ phiên tải xong rồi mới quyết định (không xét trên tập quyền rỗng khi status là idle)', async () => {
    setup('idle', ['sales.order:read']);
    const pending = run(requirePermission('sales.order:read'));
    let settled = false;
    void pending.then(() => (settled = true));
    await Promise.resolve();
    await Promise.resolve();
    expect(store.ensureLoaded).toHaveBeenCalledTimes(1);
    expect(settled).toBe(false);

    store.release();
    await expect(pending).resolves.toBe(true);
  });

  it('chờ khi status là loading', async () => {
    setup('loading', ['sales.order:read']);
    const pending = run(requireModule('sales'));
    await Promise.resolve();
    expect(store.ensureLoaded).toHaveBeenCalledTimes(1);
    store.release();
    await expect(pending).resolves.toBe(true);
  });

  it('phiên tải lỗi: từ chối (không có quyền nào)', async () => {
    setup('error', []);
    const pending = run(requirePermission('sales.order:read'));
    store.release();
    expectDenied(await pending);
  });
});
