import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  DocumentHistoryEntry,
  DocumentStatus,
  PageResultSupplierCreditNoteSummaryView,
  PageResultSupplierInvoiceSummaryView,
  SupplierCreditNoteSummaryView,
  SupplierCreditNoteView,
  SupplierCreditNoteWriteRequest,
  SupplierInvoiceSummaryView,
  SupplierInvoiceView,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withDocument, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import { isIsoDate, recentRange } from '@shared/dates';
import { compare } from '@shared/decimal/decimal';
import { isDocumentStatus } from '@shared/document';
import { map, Observable, switchMap } from 'rxjs';
import { isUuid } from '../common/lines';
import { CREDIT_KIND, paperNumber } from '../common/names';
import { ANY_DATE } from '../common/queries';
import { receiptLines } from '../common/receipt-lines';
import { awaitingCredit } from '../common/receipt-missing';

const TOPIC = 'pur.supplier_credit_note';

export interface CreditNoteFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
  supplierId?: string;
}

/** Dòng của danh sách: số hóa đơn điều chỉnh viết liền ký hiệu, loại kèm dấu phiếu đảo. */
export type CreditNoteRow = SupplierCreditNoteSummaryView & { paperNo: string; kindText: string };

export const CreditNoteListStore = signalStore(
  withPagedList<CreditNoteRow, CreditNoteFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'docDate,desc',
      url: {
        filterKeys: ['from', 'to', 'q', 'status', 'supplierId'],
        sorts: ['docDate', 'docNo', 'createdAt'],
        readFilter: ({ from, to, q, status, supplierId }) => {
          const range = recentRange();
          return {
            from: isIsoDate(from) ? from : range.from,
            to: isIsoDate(to) ? to : range.to,
            ...(q === undefined ? {} : { q }),
            ...(isDocumentStatus(status) ? { status } : {}),
            ...(isUuid(supplierId) ? { supplierId } : {}),
          };
        },
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PageResultSupplierCreditNoteSummaryView }>({
            url: '/api/supplier-credit-notes',
            query: toListParams(query),
          })
          .pipe(
            map((page) => ({
              ...page,
              items: page.items.map((row) => ({
                ...row,
                paperNo: paperNumber(row),
                kindText: `${CREDIT_KIND[row.kind]}${row.reversalOfId === null ? '' : ' (phiếu đảo)'}`,
              })),
            })),
          ),
    };
  }),
);

const TRANSITIONS = {
  submit: { url: '/api/supplier-credit-notes/{id}/submit' },
  approve: { url: '/api/supplier-credit-notes/{id}/approve' },
  returnToDraft: { url: '/api/supplier-credit-notes/{id}/return' },
  reverse: { url: '/api/supplier-credit-notes/{id}/reverse' },
} as const;

/** Một chứng từ giảm công nợ đang mở. Thao tác `reverse` trả về phiếu đảo vừa lập. */
export const CreditNoteStore = signalStore(
  withDocument<SupplierCreditNoteView, SupplierCreditNoteWriteRequest, SupplierCreditNoteWriteRequest, 'reverse'>(
    () => {
      const api = inject(ApiClient);
      return {
        topic: TOPIC,
        load: (id) =>
          api.getWithETag<OperationData, { 200: SupplierCreditNoteView }>({
            url: '/api/supplier-credit-notes/{id}',
            path: { id },
          }),
        create: (body, key) =>
          api.postWithETag<OperationData, { 201: SupplierCreditNoteView }>(
            { url: '/api/supplier-credit-notes', body },
            { context: withIdempotencyKey(key) },
          ),
        save: (id, body, ifMatch) =>
          api.putWithETag<OperationData, { 200: SupplierCreditNoteView }>(
            { url: '/api/supplier-credit-notes/{id}', path: { id }, body },
            { ifMatch },
          ),
        remove: (id, ifMatch) =>
          api
            .delete<OperationData, { 204: void }>({ url: '/api/supplier-credit-notes/{id}', path: { id } }, { ifMatch })
            .pipe(map(() => true)),
        transition: (id, action, ifMatch, key, { comment, exceptionReason }) =>
          api.postWithETag<OperationData, { 200: SupplierCreditNoteView }>(
            {
              ...TRANSITIONS[action],
              path: { id },
              body:
                action === 'approve'
                  ? { comment, exceptionReason }
                  : action === 'reverse'
                    ? { docDate: null, reason: comment }
                    : { comment },
            },
            {
              context: withIdempotencyKey(key),
              ...(action === 'submit' || action === 'reverse' || ifMatch === null ? {} : { ifMatch }),
            },
          ),
      };
    },
  ),
  withMethods((_store, api = inject(ApiClient)) => ({
    history: (id: string): Observable<DocumentHistoryEntry[]> =>
      api.get<OperationData, { 200: DocumentHistoryEntry[] }>({
        url: '/api/supplier-credit-notes/{id}/history',
        path: { id },
      }),
  })),
);

/** Hóa đơn gốc, kèm số đang chờ hóa đơn điều chỉnh của từng lần nhận hàng. */
export interface CreditedInvoice {
  id: string;
  invoice: SupplierInvoiceView;
  /** Theo id dòng nhận hàng; dòng không chờ gì thì không có. */
  awaiting: ReadonlyMap<string, string>;
}

/** Tải hóa đơn gốc để lập hoặc sửa chứng từ giảm công nợ. */
export const creditedInvoice = (api: ApiClient, id: string): Observable<CreditedInvoice> =>
  api.get<OperationData, { 200: SupplierInvoiceView }>({ url: '/api/supplier-invoices/{id}', path: { id } }).pipe(
    switchMap((invoice) =>
      receiptLines(api, { supplierId: invoice.supplierId, state: 'AWAITING_CREDIT_NOTE' }).pipe(
        map(({ lines }) => ({
          id,
          invoice,
          awaiting: new Map(
            lines
              .map((line) => [line.id, awaitingCredit(line)] as const)
              .filter(([, quantity]) => compare(quantity, '0') > 0),
          ),
        })),
      ),
    ),
  );

/** Hóa đơn hàng hóa giảm công nợ được: đã ghi sổ, không phải phiếu đảo, chưa bị đảo. */
export const creditableInvoices = (
  api: ApiClient,
  of: { q: string } | { purchaseOrderId: string },
): Observable<SupplierInvoiceSummaryView[]> =>
  api
    .get<OperationData, { 200: PageResultSupplierInvoiceSummaryView }>({
      url: '/api/supplier-invoices',
      query: { ...ANY_DATE, ...of, kind: 'GOODS', status: 'POSTED', sort: 'docDate,desc', page: 0, size: 20 },
    })
    .pipe(
      map(({ items }) =>
        items.filter(({ reversalOfId, reversedById }) => reversalOfId === null && reversedById === null),
      ),
    );
