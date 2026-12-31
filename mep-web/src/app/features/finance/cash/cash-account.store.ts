import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  CashAccountCreateRequest,
  CashAccountUpdateRequest,
  CashAccountView,
  CashKind,
  CashLedgerView,
  PageResultCashAccountView,
  StatementLayoutView,
  StatementLayoutWriteRequest,
  TransferLayoutBody,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { noTransition } from '@core/records';
import { toListParams, toStoreError, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { isKeyOf, MasterFilter, readMasterFilter } from '@shared/records';
import { catchError, map, Observable, of, throwError } from 'rxjs';
import { CASH_ACCOUNT_TOPIC } from '../common/cash-accounts';
import { CASH_KIND } from '../common/names';

export type CashAccountFilter = MasterFilter & { kind?: CashKind };

const isCashKind = isKeyOf(CASH_KIND);

export const CashAccountListStore = signalStore(
  withPagedList<CashAccountView, CashAccountFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: CASH_ACCOUNT_TOPIC,
      defaultSort: 'code,asc',
      url: {
        filterKeys: ['q', 'status', 'kind'],
        sorts: ['code', 'name', 'createdAt'],
        readFilter: ({ kind, ...others }) => ({
          ...readMasterFilter(others),
          ...(isCashKind(kind) ? { kind } : {}),
        }),
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultCashAccountView }>({
          url: '/api/cash-accounts',
          query: toListParams(query),
        }),
    };
  }),
);

export const CashAccountStore = signalStore(
  withRecord<CashAccountView, CashAccountUpdateRequest, never, CashAccountCreateRequest>(() => {
    const api = inject(ApiClient);
    return {
      topic: CASH_ACCOUNT_TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: CashAccountView }>({ url: '/api/cash-accounts/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: CashAccountView }>(
          { url: '/api/cash-accounts', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: CashAccountView }>(
          { url: '/api/cash-accounts/{id}', path: { id }, body },
          { ifMatch },
        ),
      transition: noTransition,
    };
  }),
);

/** Sổ của một quỹ trong khoảng ngày, từng phần theo con trỏ. */
export const cashLedger = (
  api: ApiClient,
  id: string,
  query: { from: string; to: string; size: number; cursor?: string },
): Observable<CashLedgerView> =>
  api.get<OperationData, { 200: CashLedgerView }>({ url: '/api/cash-accounts/{id}/ledger', path: { id }, query });

/** Lõi đòi `If-Match: "0"` cho lần khai đầu tiên. */
const NEVER_SET = '"0"';
const NEW_STATEMENT_LAYOUT: StatementLayoutView = {
  dateColumn: '',
  dateFormat: 'DMY_SLASH',
  descriptionColumns: [],
  refColumn: null,
  balanceColumn: null,
  debitColumn: null,
  creditColumn: null,
  amountColumn: null,
  thousandsSeparator: 'COMMA',
  csvDelimiter: 'COMMA',
};

/** `id` là id của quỹ; `declared` là quỹ đã khai mẫu. */
export type StatementLayout = StatementLayoutView & { id: string; declared: boolean };

export const StatementLayoutStore = signalStore(
  withRecord<StatementLayout, StatementLayoutWriteRequest, never>(() => {
    const api = inject(ApiClient);
    return {
      topic: 'fin.statement_layout',
      load: (cashAccountId) =>
        api
          .getWithETag<OperationData, { 200: StatementLayoutView }>({
            url: '/api/cash-accounts/{cashAccountId}/statement-layout',
            path: { cashAccountId },
          })
          .pipe(
            map(({ body, etag }) => ({ body: { ...body, id: cashAccountId, declared: true }, etag })),
            // Chưa khai là chuyện thường: mở mẫu trống thay vì báo không tìm thấy.
            catchError((failure: unknown) =>
              toStoreError(failure).code === 'MEP-API-NOT-FOUND'
                ? of({ body: { ...NEW_STATEMENT_LAYOUT, id: cashAccountId, declared: false }, etag: NEVER_SET })
                : throwError(() => failure),
            ),
          ),
      save: (cashAccountId, body, ifMatch) =>
        api
          .putWithETag<OperationData, { 200: StatementLayoutView }>(
            { url: '/api/cash-accounts/{cashAccountId}/statement-layout', path: { cashAccountId }, body },
            { ifMatch },
          )
          .pipe(map((saved) => ({ body: { ...saved.body, id: cashAccountId, declared: true }, etag: saved.etag }))),
      transition: noTransition,
    };
  }),
);

export type TransferLayout = TransferLayoutBody & { id: string; declared: boolean };

/** Chưa khai thì lõi trả mẫu chung kèm `ETag: "0"`. */
export const TransferLayoutStore = signalStore(
  withRecord<TransferLayout, TransferLayoutBody, never>(() => {
    const api = inject(ApiClient);
    const record =
      (id: string) =>
      ({ body, etag }: { body: TransferLayoutBody; etag: string }) => ({
        body: { ...body, id, declared: etag !== NEVER_SET },
        etag,
      });
    return {
      topic: 'fin.transfer_layout',
      load: (cashAccountId) =>
        api
          .getWithETag<OperationData, { 200: TransferLayoutBody }>({
            url: '/api/cash-accounts/{cashAccountId}/transfer-layout',
            path: { cashAccountId },
          })
          .pipe(map(record(cashAccountId))),
      save: (cashAccountId, body, ifMatch) =>
        api
          .putWithETag<OperationData, { 200: TransferLayoutBody }>(
            { url: '/api/cash-accounts/{cashAccountId}/transfer-layout', path: { cashAccountId }, body },
            { ifMatch },
          )
          .pipe(map(record(cashAccountId))),
      transition: noTransition,
    };
  }),
);
