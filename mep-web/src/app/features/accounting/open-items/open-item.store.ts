import { inject, Injectable, signal } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  ClearingStatus,
  DebtAmountsView,
  OpenItemClearingCreateRequest,
  OpenItemClearingDetailView,
  OpenItemClearingView,
  OpenItemDetailView,
  OpenItemView,
  PageResultOpenItemClearingView,
  PageResultOpenItemView,
  PartnerDebtSummaryView,
  PartnerType,
} from '@api/generated';
import { isUuid } from '@core/documents';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withPagedList } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { isKeyOf } from '@shared/records';
import { map, Observable, tap } from 'rxjs';
import { CLEARING_KIND, CLEARING_STATUS, PARTNER_NAME } from '../common/names';
import { openItemName } from '../common/open-item-choice';

export const OPEN_ITEM_TOPIC = 'acc.open_item';
export const CLEARING_TOPIC = 'acc.clearing';

export const isPartnerType = isKeyOf(PARTNER_NAME);

/** Tổng công nợ của mọi đối tác khớp bộ lọc, đi kèm từng trang. Cấp cùng chỗ với `PartnerDebtStore`. */
@Injectable()
export class DebtTotals {
  readonly value = signal<{ asOf: string; amounts: DebtAmountsView } | null>(null);
}

export interface PartnerDebtFilter {
  partnerType: PartnerType;
  partnerId?: string;
  overdueOnly?: string;
}

export type PartnerDebtRow = DebtAmountsView & { id: string };

export const PartnerDebtStore = signalStore(
  withPagedList<PartnerDebtRow, PartnerDebtFilter>(() => {
    const api = inject(ApiClient);
    const totals = inject(DebtTotals);
    return {
      topic: OPEN_ITEM_TOPIC,
      defaultSort: 'overdue,desc',
      url: {
        filterKeys: ['partnerType', 'partnerId', 'overdueOnly'],
        sorts: ['overdue', 'total', 'prepaid'],
        readFilter: ({ partnerType, partnerId, overdueOnly }) => ({
          partnerType: isPartnerType(partnerType) ? partnerType : 'CUSTOMER',
          ...(isUuid(partnerId) ? { partnerId } : {}),
          ...(overdueOnly === 'true' ? { overdueOnly } : {}),
        }),
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PartnerDebtSummaryView }>({
            url: '/api/open-items/by-partner',
            query: toListParams(query),
          })
          .pipe(
            tap((summary) => totals.value.set({ asOf: summary.asOf, amounts: summary.totals })),
            map(({ partners }) => ({
              ...partners,
              items: partners.items.map(({ partnerId, amounts }) => ({ id: partnerId, ...amounts })),
            })),
          ),
    };
  }),
);

/** Mặc định chỉ các khoản còn mở. */
export type ItemState = 'OVERDUE' | 'CLEARED';

export interface OpenItemFilter {
  q?: string;
  partnerType?: PartnerType;
  partnerId?: string;
  accountCode?: string;
  state?: ItemState;
}

export type OpenItemRow = OpenItemView & { name: string; receivable: string | null; payable: string | null };

const isItemState = (value: string | undefined): value is ItemState => value === 'OVERDUE' || value === 'CLEARED';

export const OpenItemListStore = signalStore(
  withPagedList<OpenItemRow, OpenItemFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: OPEN_ITEM_TOPIC,
      defaultSort: 'docDate,desc',
      url: {
        filterKeys: ['q', 'partnerType', 'partnerId', 'accountCode', 'state'],
        sorts: ['docDate', 'dueDate', 'createdAt'],
        readFilter: ({ q, partnerType, partnerId, accountCode, state }) => ({
          ...(q === undefined ? {} : { q }),
          ...(isPartnerType(partnerType) ? { partnerType } : {}),
          ...(isUuid(partnerId) ? { partnerId } : {}),
          ...(accountCode === undefined ? {} : { accountCode }),
          ...(isItemState(state) ? { state } : {}),
        }),
      },
      load: ({ filter: { state, ...filter }, ...query }) =>
        api
          .get<OperationData, { 200: PageResultOpenItemView }>({
            url: '/api/open-items',
            query: toListParams({
              ...query,
              filter: { ...filter, status: state === 'CLEARED' ? 'CLEARED' : 'OPEN', overdue: state === 'OVERDUE' },
            }),
          })
          .pipe(
            map((page) => ({
              ...page,
              items: page.items.map((item) => ({
                ...item,
                name: openItemName(item, item.sourceDocNo),
                receivable: item.side === 'DEBIT' ? item.openAmount : null,
                payable: item.side === 'CREDIT' ? item.openAmount : null,
              })),
            })),
          ),
    };
  }),
);

export interface ClearingFilter {
  partnerId?: string;
  status?: ClearingStatus;
}

export type ClearingRow = OpenItemClearingView & { kindText: string };

const isClearingStatus = isKeyOf(CLEARING_STATUS);

export const ClearingListStore = signalStore(
  withPagedList<ClearingRow, ClearingFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: CLEARING_TOPIC,
      defaultSort: 'createdAt,desc',
      url: {
        filterKeys: ['partnerId', 'status'],
        sorts: ['createdAt'],
        readFilter: ({ partnerId, status }) => ({
          ...(isUuid(partnerId) ? { partnerId } : {}),
          ...(isClearingStatus(status) ? { status } : {}),
        }),
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PageResultOpenItemClearingView }>({
            url: '/api/open-item-clearings',
            query: toListParams(query),
          })
          .pipe(
            map((page) => ({
              ...page,
              items: page.items.map((row) => ({ ...row, kindText: CLEARING_KIND[row.kind] })),
            })),
          ),
    };
  }),
);

/** Một khoản, một lần khớp, và hai việc làm được: khớp, hủy khớp. */
@Injectable({ providedIn: 'root' })
export class OpenItems {
  private readonly api = inject(ApiClient);

  get(id: string): Observable<OpenItemDetailView> {
    return this.api.get<OperationData, { 200: OpenItemDetailView }>({ url: '/api/open-items/{id}', path: { id } });
  }

  clearing(id: string): Observable<OpenItemClearingDetailView> {
    return this.api.get<OperationData, { 200: OpenItemClearingDetailView }>({
      url: '/api/open-item-clearings/{id}',
      path: { id },
    });
  }

  clear(body: OpenItemClearingCreateRequest, key: string): Observable<OpenItemClearingDetailView> {
    return this.api.post<OperationData, { 201: OpenItemClearingDetailView }>(
      { url: '/api/open-item-clearings', body },
      { context: withIdempotencyKey(key) },
    );
  }

  cancel({ id, version }: OpenItemClearingView, reason: string, key: string): Observable<OpenItemClearingDetailView> {
    return this.api.post<OperationData, { 200: OpenItemClearingDetailView }>(
      { url: '/api/open-item-clearings/{id}/cancel', path: { id }, body: { reason } },
      { ifMatch: `"${String(version)}"`, context: withIdempotencyKey(key) },
    );
  }
}
