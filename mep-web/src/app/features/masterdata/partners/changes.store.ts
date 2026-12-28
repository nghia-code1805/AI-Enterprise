import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type { PageResultCustomerCreditLimitChangeView, PageResultPartnerIdentityChangeView } from '@api/generated';
import type { CustomerCreditLimitChangeView, PartnerIdentityChangeView } from '@api/generated';
import { toListParams, withPagedList } from '@core/state';
import { signalStore } from '@ngrx/signals';

/** Mỗi đối tác có ít đề nghị; hiện các đề nghị gần nhất, không phân trang. */
const RECENT = 50;

/** Các đề nghị tăng hạn mức công nợ của một khách hàng. */
export const CreditLimitChangesStore = signalStore(
  withPagedList<CustomerCreditLimitChangeView, { customerId?: string }>(() => {
    const api = inject(ApiClient);
    return {
      topic: 'md.customer_credit_limit_change',
      defaultSort: 'createdAt,desc',
      defaultSize: RECENT,
      load: (query) =>
        api.get<OperationData, { 200: PageResultCustomerCreditLimitChangeView }>({
          url: '/api/customer-credit-limit-changes',
          query: toListParams(query),
        }),
    };
  }),
);

/** Các đề nghị đổi tên, mã số thuế của một khách hàng hoặc nhà cung cấp. */
export const IdentityChangesStore = signalStore(
  withPagedList<PartnerIdentityChangeView, { partnerId?: string }>(() => {
    const api = inject(ApiClient);
    return {
      topic: 'md.partner_identity_change',
      defaultSort: 'createdAt,desc',
      defaultSize: RECENT,
      load: (query) =>
        api.get<OperationData, { 200: PageResultPartnerIdentityChangeView }>({
          url: '/api/partner-identity-changes',
          query: toListParams(query),
        }),
    };
  }),
);
