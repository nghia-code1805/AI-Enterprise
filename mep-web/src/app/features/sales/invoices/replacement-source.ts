import { computed, inject, Signal } from '@angular/core';
import { ApiClient } from '@api/api-client';
import type { CustomerView, SalesInvoiceView } from '@api/generated';
import { SessionStore } from '@core/session';
import { RelatedData, relatedData } from '@core/state';
import { catchError, map, of, switchMap } from 'rxjs';
import { customerOf, invoiceOf } from './invoice.store';

/** Hóa đơn đang sai và người mua theo danh mục hiện nay. */
export interface Replaced {
  old: SalesInvoiceView;
  customer: CustomerView | null;
}

/** Tải hai thứ form thay thế cần, theo id hóa đơn cũ. Gọi ở khởi tạo thuộc tính của trang. */
export function replacedInvoice(id: Signal<string | null>): RelatedData<Replaced | null> {
  const api = inject(ApiClient);
  const session = inject(SessionStore);
  const record = computed(() => {
    const oldId = id();
    return oldId === null ? null : { id: oldId };
  });
  return relatedData<{ id: string }, Replaced | null>(record, [], null, (found) =>
    invoiceOf(api, found.id).pipe(
      switchMap((old) =>
        // Không đọc được danh mục thì vẫn lập được: form chỉ bớt phần so sánh người mua.
        (session.can('masterdata.customer:read')
          ? customerOf(api, old.customerId).pipe(catchError(() => of(null)))
          : of(null)
        ).pipe(map((customer) => ({ old, customer }))),
      ),
    ),
  );
}
