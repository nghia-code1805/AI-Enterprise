import { DestroyRef, inject, Injectable, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  PageResultRoleSummary,
  PageResultUserSummary,
  PermissionView,
  RoleRequest,
  RoleSummary,
  RoleUpdateRequest,
  RoleView,
  UserSummary,
} from '@api/generated';
import type { ApiError } from '@core/errors';
import { withIdempotencyKey } from '@core/http';
import { toListParams, toStoreError, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { throwError } from 'rxjs';

export interface RoleFilter {
  q?: string;
}

export const RoleListStore = signalStore(
  withPagedList<RoleSummary, RoleFilter>(() => {
    const api = inject(ApiClient);
    return {
      defaultSort: 'name,asc',
      url: {
        filterKeys: ['q'],
        sorts: ['name', 'createdAt'],
        readFilter: ({ q }) => (q === undefined ? {} : { q }),
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultRoleSummary }>({ url: '/api/roles', query: toListParams(query) }),
    };
  }),
);

/** Người đang giữ một vai trò. */
export const RoleHolderStore = signalStore(
  withPagedList<UserSummary, { roleId?: string }>(() => {
    const api = inject(ApiClient);
    return {
      defaultSort: 'displayName,asc',
      load: (query) =>
        api.get<OperationData, { 200: PageResultUserSummary }>({ url: '/api/users', query: toListParams(query) }),
    };
  }),
);

export const RoleStore = signalStore(
  withRecord<RoleView, RoleUpdateRequest, never, RoleRequest>(() => {
    const api = inject(ApiClient);
    return {
      load: (id) => api.getWithETag<OperationData, { 200: RoleView }>({ url: '/api/roles/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: RoleView }>(
          { url: '/api/roles', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: RoleView }>({ url: '/api/roles/{id}', path: { id }, body }, { ifMatch }),
      remove: (id, ifMatch) =>
        api.delete<OperationData, { 204: void }>({ url: '/api/roles/{id}', path: { id } }, { ifMatch }),
      transition: () => throwError(() => new Error('Vai trò không có bước chuyển trạng thái.')),
    };
  }),
);

/** Danh mục quyền của lõi; cố định trong một bản phát hành nên tải một lần cho mỗi trang. */
@Injectable()
export class PermissionCatalog {
  private readonly api = inject(ApiClient);
  private readonly destroyRef = inject(DestroyRef);

  /** `null` là chưa tải xong. */
  readonly permissions = signal<readonly PermissionView[] | null>(null);
  readonly error = signal<ApiError | null>(null);

  load(): void {
    this.error.set(null);
    this.api
      .get<OperationData, { 200: PermissionView[] }>({ url: '/api/permissions' })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (permissions) => {
          this.permissions.set(permissions);
        },
        error: (failure: unknown) => {
          this.error.set(toStoreError(failure));
        },
      });
  }
}
