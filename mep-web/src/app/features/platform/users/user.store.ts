import { inject, Injectable, signal } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  AccountRequestView,
  AppUserStatus,
  AssignmentView,
  AssignRequest,
  OrgUnitView,
  PageResultOrgUnitView,
  PageResultUserSummary,
  UpdateUserRequest,
  UserSummary,
  UserView,
} from '@api/generated';
import type { ApiError } from '@core/errors';
import { withIdempotencyKey } from '@core/http';
import { AllRows, allRows, toListParams, toStoreError, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { Observable, Subscription, throwError } from 'rxjs';
import { isKeyOf, USER_STATUS } from '../common/names';

export interface UserFilter {
  q?: string;
  status?: AppUserStatus;
  roleId?: string;
  /** Chỉ người chưa giữ vai trò nào. */
  withoutRole?: 'true';
}

const isUserStatus = isKeyOf(USER_STATUS);

/** Đọc bộ lọc từ địa chỉ trang; giá trị lạ thì bỏ. "Chưa có vai trò" và "giữ vai trò X" loại nhau. */
export function readUserFilter({ q, status, roleId, withoutRole }: Partial<Record<string, string>>): UserFilter {
  return {
    ...(q === undefined ? {} : { q }),
    ...(isUserStatus(status) ? { status } : {}),
    ...(withoutRole === 'true' ? { withoutRole } : roleId === undefined ? {} : { roleId }),
  };
}

export const UserListStore = signalStore(
  withPagedList<UserSummary, UserFilter>(() => {
    const api = inject(ApiClient);
    return {
      defaultSort: 'displayName,asc',
      url: {
        filterKeys: ['q', 'status', 'roleId', 'withoutRole'],
        sorts: ['displayName', 'createdAt'],
        readFilter: readUserFilter,
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultUserSummary }>({ url: '/api/users', query: toListParams(query) }),
    };
  }),
);

/** Hồ sơ đang mở. Khóa và mở lại không đi qua đây mà là yêu cầu tài khoản (ADR 0024). */
export const UserStore = signalStore(
  withRecord<UserView, UpdateUserRequest, never, never>(() => {
    const api = inject(ApiClient);
    return {
      load: (id) => api.getWithETag<OperationData, { 200: UserView }>({ url: '/api/users/{id}', path: { id } }),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: UserView }>({ url: '/api/users/{id}', path: { id }, body }, { ifMatch }),
      transition: () => throwError(() => new Error('Hồ sơ người dùng không có bước chuyển trạng thái.')),
    };
  }),
);

/** Các vai trò một người đang giữ, và lệnh giao, thu hồi, khóa, mở lại. */
@Injectable()
export class UserAccess {
  private readonly api = inject(ApiClient);
  private loading?: Subscription;

  /** `null` là chưa tải xong lần nào. */
  readonly assignments = signal<readonly AssignmentView[] | null>(null);
  readonly error = signal<ApiError | null>(null);

  load(userId: string): void {
    this.loading?.unsubscribe();
    this.error.set(null);
    this.loading = this.api
      .get<OperationData, { 200: AssignmentView[] }>({ url: '/api/users/{id}/roles', path: { id: userId } })
      .subscribe({
        next: (rows) => {
          this.assignments.set(rows);
        },
        error: (failure: unknown) => {
          this.error.set(toStoreError(failure));
        },
      });
  }

  assign(userId: string, body: AssignRequest, key: string): Observable<AssignmentView> {
    return this.api.post<OperationData, { 201: AssignmentView }>(
      { url: '/api/users/{id}/roles', path: { id: userId }, body },
      { context: withIdempotencyKey(key) },
    );
  }

  revoke(assignmentId: string): Observable<unknown> {
    return this.api.delete<OperationData, { 204: void }>({
      url: '/api/user-roles/{id}',
      path: { id: assignmentId },
    });
  }

  /** Khóa: hồ sơ mất quyền ngay. Mở lại: hồ sơ có quyền ngay, đăng nhập được khi đội vận hành làm xong. */
  changeAccount(action: 'disable' | 'enable', userId: string, key: string): Observable<AccountRequestView> {
    const url = action === 'disable' ? '/api/account-requests/disable' : '/api/account-requests/enable';
    return this.api.post<OperationData, { 201: AccountRequestView }>(
      { url, body: { userId } },
      { context: withIdempotencyKey(key) },
    );
  }
}

/** Cả cây đơn vị đang dùng, để chọn nơi vai trò có hiệu lực. */
@Injectable()
export class OrgUnitTree {
  private readonly api = inject(ApiClient);

  readonly units: AllRows<OrgUnitView> = allRows({
    topic: 'md.org_unit',
    load: (page) =>
      this.api.get<OperationData, { 200: PageResultOrgUnitView }>({
        url: '/api/org-units',
        query: { ...page, status: 'ACTIVE', sort: 'code,asc' },
      }),
  });
}
