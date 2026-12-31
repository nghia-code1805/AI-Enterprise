import { inject, Injectable, signal } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  DocumentHistoryEntry,
  OpeningBalanceCreateRequest,
  OpeningBalanceView,
  PageResultOpeningAccountLineView,
  PageResultOpeningAssetLineView,
  PageResultOpeningDeferredLineView,
  PageResultOpeningOpenItemLineView,
  PageResultOpeningWipLineView,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { PageResult, withDocument, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import type { MepColumn } from '@ui';
import { map, Observable } from 'rxjs';

const TOPIC = 'acc.opening_balance';

export type Section = 'ACCOUNT' | 'OPEN_ITEM' | 'FIXED_ASSET' | 'DEFERRED_EXPENSE' | 'WORK_IN_PROGRESS';

/** Dòng của một phần; mỗi phần một dạng, cột khai theo tên trường của lõi. */
export type OpeningLine = object & { lineNo: number };

export interface SectionInfo {
  key: Section;
  label: string;
  /** Loại tệp nhập. */
  importKind: string;
  /** Tên danh sách dòng trong lỗi của lõi: `openItems[3].debit`. */
  field: string;
  hint: string;
  columns: readonly MepColumn<OpeningLine>[];
}

const LINE_NO: MepColumn<OpeningLine> = { field: 'lineNo', header: 'Dòng' };

/** Năm phần của số dư đầu kỳ, theo thứ tự nên nhập. */
export const SECTIONS: readonly SectionInfo[] = [
  {
    key: 'ACCOUNT',
    label: 'Số dư tài khoản',
    importKind: 'OPENING_ACCOUNT',
    field: 'accounts',
    hint: 'Số dư mọi tài khoản loại 1 đến 4. Bốn phần sau là chi tiết của các tài khoản này và phải cộng lại đúng bằng.',
    columns: [
      LINE_NO,
      { field: 'accountCode', header: 'Tài khoản' },
      { field: 'debit', header: 'Dư Nợ', type: 'money' },
      { field: 'credit', header: 'Dư Có', type: 'money' },
      { field: 'description', header: 'Diễn giải' },
    ],
  },
  {
    key: 'OPEN_ITEM',
    label: 'Công nợ theo hóa đơn',
    importKind: 'OPENING_OPEN_ITEM',
    field: 'openItems',
    hint: 'Từng hóa đơn còn nợ của khách hàng (131) và nhà cung cấp (331), để về sau thu, chi đúng hóa đơn.',
    columns: [
      LINE_NO,
      { field: 'accountCode', header: 'Tài khoản' },
      {
        field: 'partnerId',
        header: 'Đối tượng',
        type: 'ref',
        refKind: (line) => (line as OpeningLine & { partnerType: 'CUSTOMER' | 'SUPPLIER' }).partnerType,
      },
      { field: 'invoiceNo', header: 'Hóa đơn' },
      { field: 'invoiceDate', header: 'Ngày hóa đơn', type: 'date' },
      { field: 'dueDate', header: 'Hạn thanh toán', type: 'date' },
      { field: 'debit', header: 'Dư Nợ', type: 'money' },
      { field: 'credit', header: 'Dư Có', type: 'money' },
    ],
  },
  {
    key: 'FIXED_ASSET',
    label: 'Tài sản cố định',
    importKind: 'OPENING_FIXED_ASSET',
    field: 'assets',
    hint: 'Từng tài sản với nguyên giá, hao mòn đã trích và số tháng còn lại. Khấu hao tiếp từ tháng chuyển đổi.',
    columns: [
      LINE_NO,
      { field: 'code', header: 'Mã' },
      { field: 'name', header: 'Tên' },
      { field: 'orgUnitId', header: 'Bộ phận', type: 'ref', refKind: 'ORG_UNIT' },
      { field: 'originalCost', header: 'Nguyên giá', type: 'money' },
      { field: 'accumulatedDepreciation', header: 'Đã khấu hao', type: 'money' },
      { field: 'remainingMonths', header: 'Số tháng còn lại' },
      { field: 'expenseAccount', header: 'Tài khoản chi phí' },
    ],
  },
  {
    key: 'DEFERRED_EXPENSE',
    label: 'Chi phí chờ phân bổ',
    importKind: 'OPENING_DEFERRED_EXPENSE',
    field: 'deferredItems',
    hint: 'Từng khoản 242 còn phân bổ dở, với số tiền và số tháng còn lại.',
    columns: [
      LINE_NO,
      { field: 'code', header: 'Mã' },
      { field: 'name', header: 'Tên' },
      { field: 'orgUnitId', header: 'Bộ phận', type: 'ref', refKind: 'ORG_UNIT' },
      { field: 'remainingAmount', header: 'Còn phân bổ', type: 'money' },
      { field: 'remainingPeriods', header: 'Số tháng còn lại' },
      { field: 'expenseAccount', header: 'Tài khoản chi phí' },
    ],
  },
  {
    key: 'WORK_IN_PROGRESS',
    label: 'Sản xuất dở dang',
    importKind: 'OPENING_WIP',
    field: 'wipItems',
    hint: 'Chi phí dở dang (154) của từng lệnh sản xuất đang làm. Chỉ cần khi có lệnh làm dở, và lệnh đó đã được duyệt.',
    columns: [
      LINE_NO,
      { field: 'productionOrderId', header: 'Lệnh sản xuất', type: 'ref', refKind: 'DOCUMENT' },
      { field: 'accountCode', header: 'Tài khoản' },
      { field: 'materialAmount', header: 'Nguyên vật liệu', type: 'money' },
      { field: 'laborAmount', header: 'Nhân công', type: 'money' },
      { field: 'overheadAmount', header: 'Chi phí chung', type: 'money' },
    ],
  },
];

const TRANSITIONS = {
  submit: { url: '/api/opening-balances/{id}/submit' },
  approve: { url: '/api/opening-balances/{id}/approve' },
  returnToDraft: { url: '/api/opening-balances/{id}/return' },
} as const;

/** Chứng từ số dư đầu kỳ đang mở. Không sửa được tại chỗ: dòng vào bằng tệp, sai thông tin chung thì xóa nháp lập lại. */
export const OpeningStore = signalStore(
  withDocument<OpeningBalanceView, never, OpeningBalanceCreateRequest>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: OpeningBalanceView }>({
          url: '/api/opening-balances/{id}',
          path: { id },
        }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: OpeningBalanceView }>(
          { url: '/api/opening-balances', body },
          { context: withIdempotencyKey(key) },
        ),
      save: () => {
        throw new Error('Số dư đầu kỳ không sửa tại chỗ.');
      },
      remove: (id, ifMatch) =>
        api
          .delete<OperationData, { 204: void }>({ url: '/api/opening-balances/{id}', path: { id } }, { ifMatch })
          .pipe(map(() => true)),
      transition: (id, action, ifMatch, key, { comment, exceptionReason }) =>
        api.postWithETag<OperationData, { 200: OpeningBalanceView }>(
          {
            ...TRANSITIONS[action],
            path: { id },
            body: action === 'approve' ? { comment, exceptionReason } : { comment },
          },
          { context: withIdempotencyKey(key), ...(action === 'submit' || ifMatch === null ? {} : { ifMatch }) },
        ),
    };
  }),
  withMethods((_store, api = inject(ApiClient)) => ({
    history: (id: string): Observable<DocumentHistoryEntry[]> =>
      api.get<OperationData, { 200: DocumentHistoryEntry[] }>({
        url: '/api/opening-balances/{id}/history',
        path: { id },
      }),
  })),
);

/** Chứng từ và phần mà `OpeningLineStore` đang xem; cấp cùng kho. */
@Injectable()
export class OpeningPart {
  readonly documentId = signal('');
  readonly section = signal<Section>('ACCOUNT');
}

export const OpeningLineStore = signalStore(
  withPagedList<OpeningLine, object>(() => {
    const api = inject(ApiClient);
    const part = inject(OpeningPart);
    return {
      topic: TOPIC,
      defaultSize: 50,
      load: ({ page, size }) => linesOf(api, part.section(), part.documentId(), { page, size }),
    };
  }),
);

function linesOf(api: ApiClient, section: Section, id: string, query: object): Observable<PageResult<OpeningLine>> {
  const path = { id };
  switch (section) {
    case 'ACCOUNT':
      return api.get<OperationData, { 200: PageResultOpeningAccountLineView }>({
        url: '/api/opening-balances/{id}/account-lines',
        path,
        query,
      });
    case 'OPEN_ITEM':
      return api.get<OperationData, { 200: PageResultOpeningOpenItemLineView }>({
        url: '/api/opening-balances/{id}/open-item-lines',
        path,
        query,
      });
    case 'FIXED_ASSET':
      return api.get<OperationData, { 200: PageResultOpeningAssetLineView }>({
        url: '/api/opening-balances/{id}/asset-lines',
        path,
        query,
      });
    case 'DEFERRED_EXPENSE':
      return api.get<OperationData, { 200: PageResultOpeningDeferredLineView }>({
        url: '/api/opening-balances/{id}/deferred-lines',
        path,
        query,
      });
    case 'WORK_IN_PROGRESS':
      return api.get<OperationData, { 200: PageResultOpeningWipLineView }>({
        url: '/api/opening-balances/{id}/wip-lines',
        path,
        query,
      });
  }
}
