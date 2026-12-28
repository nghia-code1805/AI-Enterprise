import { inject, Injectable } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  AccountRequestStatus,
  AccountRequestView,
  CreateAccountRequest,
  ImportSummary,
  PageResultAccountRequestView,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withPagedList } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { from, Observable, switchMap } from 'rxjs';
import { isKeyOf, REQUEST_STATUS } from '../common/names';

export interface RequestFilter {
  status?: AccountRequestStatus;
}

export const isRequestStatus = isKeyOf(REQUEST_STATUS);

export const AccountRequestListStore = signalStore(
  withPagedList<AccountRequestView, RequestFilter>(() => {
    const api = inject(ApiClient);
    return {
      defaultSort: 'createdAt,desc',
      url: {
        filterKeys: ['status'],
        sorts: ['createdAt', 'status'],
        readFilter: ({ status }) => (isRequestStatus(status) ? { status } : {}),
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultAccountRequestView }>({
          url: '/api/account-requests',
          query: toListParams(query),
        }),
    };
  }),
);

/** Gửi yêu cầu tạo tài khoản: từng người, hoặc cả tệp CSV (lõi nhận dòng đúng ngay, trả lý do của từng dòng sai). */
@Injectable({ providedIn: 'root' })
export class AccountRequests {
  private readonly api = inject(ApiClient);

  create(body: CreateAccountRequest, key: string): Observable<AccountRequestView> {
    return this.api.post<OperationData, { 201: AccountRequestView }>(
      { url: '/api/account-requests', body },
      { context: withIdempotencyKey(key) },
    );
  }

  importCsv(file: File, key: string): Observable<ImportSummary> {
    return from(file.arrayBuffer()).pipe(
      switchMap((content) =>
        this.api.upload<OperationData, { 200: ImportSummary }>(
          { url: '/api/account-requests/import' },
          content,
          'text/csv',
          { context: withIdempotencyKey(key) },
        ),
      ),
    );
  }
}
