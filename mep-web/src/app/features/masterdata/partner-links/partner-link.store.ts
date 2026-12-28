import { inject, Injectable } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  CustomerSupplierLinkCreateRequest,
  CustomerSupplierLinkSuggestionView,
  CustomerSupplierLinkView,
  LinkStatus,
  PageResultCustomerSupplierLinkSuggestionView,
  PageResultCustomerSupplierLinkView,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import type { MepOption, MepTagView } from '@ui';
import { Observable, throwError } from 'rxjs';
import { isKeyOf } from '../common/master-status';

const TOPIC = 'md.customer_supplier_link';

export const LINK_STATUS: Readonly<Record<LinkStatus, MepTagView>> = {
  PENDING: { label: 'Chờ duyệt', tone: 'waiting' },
  ACTIVE: { label: 'Đang hiệu lực', tone: 'good' },
  INACTIVE: { label: 'Đã ngừng', tone: 'neutral' },
  CANCELLED: { label: 'Đã hủy', tone: 'neutral' },
};

export const LINK_STATUS_OPTIONS: readonly MepOption[] = Object.entries(LINK_STATUS).map(([value, { label }]) => ({
  value,
  label,
}));

export const isLinkStatus = isKeyOf(LINK_STATUS);

export interface LinkFilter {
  status?: LinkStatus;
}

/** Các liên kết đã lập, mới nhất trước. */
export const PartnerLinkListStore = signalStore(
  withPagedList<CustomerSupplierLinkView, LinkFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'createdAt,desc',
      url: {
        filterKeys: ['status'],
        sorts: ['createdAt', 'effectiveFrom', 'taxCode'],
        readFilter: ({ status }) => (isLinkStatus(status) ? { status } : {}),
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultCustomerSupplierLinkView }>({
          url: '/api/customer-supplier-links',
          query: toListParams(query),
        }),
    };
  }),
);

/** Các cặp cùng mã số thuế mà chưa liên kết. Cặp đã đề nghị thì rời danh sách, nên một trang đầu là đủ. */
export const LinkSuggestionStore = signalStore(
  withPagedList<CustomerSupplierLinkSuggestionView, object>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'taxCode,asc',
      load: (query) =>
        api.get<OperationData, { 200: PageResultCustomerSupplierLinkSuggestionView }>({
          url: '/api/customer-supplier-links/suggestions',
          query: toListParams(query),
        }),
    };
  }),
);

export type LinkAction = 'approve' | 'cancel' | 'deactivate';

const ACTIONS = {
  approve: { url: '/api/customer-supplier-links/{id}/approve' },
  cancel: { url: '/api/customer-supplier-links/{id}/cancel' },
  deactivate: { url: '/api/customer-supplier-links/{id}/deactivate' },
} as const satisfies Record<LinkAction, { url: string }>;

/** Một liên kết đang mở. Nội dung không sửa được sau khi đề nghị, chỉ đổi trạng thái. */
export const PartnerLinkStore = signalStore(
  withRecord<CustomerSupplierLinkView, never, LinkAction, never>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: CustomerSupplierLinkView }>({
          url: '/api/customer-supplier-links/{id}',
          path: { id },
        }),
      save: () => throwError(() => new Error('Liên kết bù trừ không sửa được sau khi đề nghị.')),
      transition: (id, action, ifMatch, key) =>
        api.postWithETag<OperationData, { 200: CustomerSupplierLinkView }>(
          { ...ACTIONS[action], path: { id } },
          { context: withIdempotencyKey(key), ...(ifMatch === null ? {} : { ifMatch }) },
        ),
    };
  }),
);

/** Gửi đề nghị liên kết. */
@Injectable({ providedIn: 'root' })
export class PartnerLinkRequests {
  private readonly api = inject(ApiClient);

  propose(body: CustomerSupplierLinkCreateRequest, key: string): Observable<CustomerSupplierLinkView> {
    return this.api.post<OperationData, { 201: CustomerSupplierLinkView }>(
      { url: '/api/customer-supplier-links', body },
      { context: withIdempotencyKey(key) },
    );
  }
}
