import { inject, Injectable } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  AssetAcquisitionView,
  AssetAcquisitionWriteRequest,
  DeferredExpenseRecognitionView,
  DeferredExpenseRecognitionWriteRequest,
  DeferredExpenseView,
  DocumentHistoryEntry,
  FixedAssetView,
  PageResultAssetAcquisitionView,
  PageResultDeferredExpenseRecognitionView,
  PageResultDeferredExpenseView,
  PageResultFixedAssetView,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import type { PageResult, RecordResult } from '@core/state';
import { map, Observable } from 'rxjs';
import type { Card, CardChanges, CardRow, SourceContent, SourceDocument } from './card';

export type SourceAction = 'submit' | 'approve' | 'returnToDraft' | 'reverse';

/** Lời gọi lõi của một loại thẻ và chứng từ ghi nhận của nó, đổi tên trường về tên chung. */
export abstract class CardApi {
  abstract readonly cardTopic: string;
  abstract readonly sourceTopic: string;

  abstract cards(query: object): Observable<PageResult<CardRow>>;
  abstract card(id: string): Observable<RecordResult<Card>>;
  abstract saveCard(id: string, changes: CardChanges, ifMatch: string): Observable<RecordResult<Card>>;

  abstract sources(query: object): Observable<PageResult<SourceDocument>>;
  abstract source(id: string): Observable<RecordResult<SourceDocument>>;
  abstract create(content: SourceContent, key: string): Observable<RecordResult<SourceDocument>>;
  abstract save(id: string, content: SourceContent, ifMatch: string): Observable<RecordResult<SourceDocument>>;
  abstract remove(id: string, ifMatch: string): Observable<unknown>;
  abstract transition(
    id: string,
    action: SourceAction,
    body: object,
    key: string,
    ifMatch: string | null,
  ): Observable<RecordResult<SourceDocument>>;
  abstract history(id: string): Observable<DocumentHistoryEntry[]>;
}

const mapBody =
  <T, R>(change: (body: T) => R) =>
  ({ body, etag }: RecordResult<T>): RecordResult<R> => ({ body: change(body), etag });

const mapPage =
  <T, R>(change: (row: T) => R) =>
  (page: PageResult<T>): PageResult<R> => ({ ...page, items: page.items.map(change) });

const options = (key: string, ifMatch: string | null) => ({
  context: withIdempotencyKey(key),
  ...(ifMatch === null ? {} : { ifMatch }),
});

const ACQUISITION = {
  submit: { url: '/api/asset-acquisitions/{id}/submit' },
  approve: { url: '/api/asset-acquisitions/{id}/approve' },
  returnToDraft: { url: '/api/asset-acquisitions/{id}/return' },
  reverse: { url: '/api/asset-acquisitions/{id}/reverse' },
} as const;

@Injectable()
export class AssetCardApi extends CardApi {
  private readonly api = inject(ApiClient);

  readonly cardTopic = 'acc.fixed_asset';
  readonly sourceTopic = 'acc.asset_acquisition';

  cards(query: object): Observable<PageResult<CardRow>> {
    return this.api.get<OperationData, { 200: PageResultFixedAssetView }>({ url: '/api/fixed-assets', query });
  }

  card(id: string): Observable<RecordResult<Card>> {
    return this.api
      .getWithETag<OperationData, { 200: FixedAssetView }>({ url: '/api/fixed-assets/{id}', path: { id } })
      .pipe(map(mapBody(assetCard)));
  }

  saveCard(id: string, body: CardChanges, ifMatch: string): Observable<RecordResult<Card>> {
    return this.api
      .putWithETag<OperationData, { 200: FixedAssetView }>(
        { url: '/api/fixed-assets/{id}', path: { id }, body },
        { ifMatch },
      )
      .pipe(map(mapBody(assetCard)));
  }

  sources(query: object): Observable<PageResult<SourceDocument>> {
    return this.api
      .get<OperationData, { 200: PageResultAssetAcquisitionView }>({ url: '/api/asset-acquisitions', query })
      .pipe(map(mapPage(acquisition)));
  }

  source(id: string): Observable<RecordResult<SourceDocument>> {
    return this.api
      .getWithETag<OperationData, { 200: AssetAcquisitionView }>({ url: '/api/asset-acquisitions/{id}', path: { id } })
      .pipe(map(mapBody(acquisition)));
  }

  create(content: SourceContent, key: string): Observable<RecordResult<SourceDocument>> {
    return this.api
      .postWithETag<OperationData, { 201: AssetAcquisitionView }>(
        { url: '/api/asset-acquisitions', body: acquisitionRequest(content) },
        { context: withIdempotencyKey(key) },
      )
      .pipe(map(mapBody(acquisition)));
  }

  save(id: string, content: SourceContent, ifMatch: string): Observable<RecordResult<SourceDocument>> {
    return this.api
      .putWithETag<OperationData, { 200: AssetAcquisitionView }>(
        { url: '/api/asset-acquisitions/{id}', path: { id }, body: acquisitionRequest(content) },
        { ifMatch },
      )
      .pipe(map(mapBody(acquisition)));
  }

  remove(id: string, ifMatch: string): Observable<unknown> {
    return this.api
      .delete<OperationData, { 204: void }>({ url: '/api/asset-acquisitions/{id}', path: { id } }, { ifMatch })
      .pipe(map(() => true));
  }

  transition(id: string, action: SourceAction, body: object, key: string, ifMatch: string | null) {
    return this.api
      .postWithETag<OperationData, { 200: AssetAcquisitionView }>(
        { ...ACQUISITION[action], path: { id }, body },
        options(key, ifMatch),
      )
      .pipe(map(mapBody(acquisition)));
  }

  history(id: string): Observable<DocumentHistoryEntry[]> {
    return this.api.get<OperationData, { 200: DocumentHistoryEntry[] }>({
      url: '/api/asset-acquisitions/{id}/history',
      path: { id },
    });
  }
}

const RECOGNITION = {
  submit: { url: '/api/deferred-expense-recognitions/{id}/submit' },
  approve: { url: '/api/deferred-expense-recognitions/{id}/approve' },
  returnToDraft: { url: '/api/deferred-expense-recognitions/{id}/return' },
  reverse: { url: '/api/deferred-expense-recognitions/{id}/reverse' },
} as const;

@Injectable()
export class ExpenseCardApi extends CardApi {
  private readonly api = inject(ApiClient);

  readonly cardTopic = 'acc.deferred_expense';
  readonly sourceTopic = 'acc.deferred_expense_recognition';

  cards(query: object): Observable<PageResult<CardRow>> {
    return this.api.get<OperationData, { 200: PageResultDeferredExpenseView }>({
      url: '/api/deferred-expenses',
      query,
    });
  }

  card(id: string): Observable<RecordResult<Card>> {
    return this.api
      .getWithETag<OperationData, { 200: DeferredExpenseView }>({ url: '/api/deferred-expenses/{id}', path: { id } })
      .pipe(map(mapBody(expenseCard)));
  }

  saveCard(id: string, body: CardChanges, ifMatch: string): Observable<RecordResult<Card>> {
    return this.api
      .putWithETag<OperationData, { 200: DeferredExpenseView }>(
        { url: '/api/deferred-expenses/{id}', path: { id }, body },
        { ifMatch },
      )
      .pipe(map(mapBody(expenseCard)));
  }

  sources(query: object): Observable<PageResult<SourceDocument>> {
    return this.api
      .get<OperationData, { 200: PageResultDeferredExpenseRecognitionView }>({
        url: '/api/deferred-expense-recognitions',
        query,
      })
      .pipe(map(mapPage(recognition)));
  }

  source(id: string): Observable<RecordResult<SourceDocument>> {
    return this.api
      .getWithETag<OperationData, { 200: DeferredExpenseRecognitionView }>({
        url: '/api/deferred-expense-recognitions/{id}',
        path: { id },
      })
      .pipe(map(mapBody(recognition)));
  }

  create(content: SourceContent, key: string): Observable<RecordResult<SourceDocument>> {
    return this.api
      .postWithETag<OperationData, { 201: DeferredExpenseRecognitionView }>(
        { url: '/api/deferred-expense-recognitions', body: recognitionRequest(content) },
        { context: withIdempotencyKey(key) },
      )
      .pipe(map(mapBody(recognition)));
  }

  save(id: string, content: SourceContent, ifMatch: string): Observable<RecordResult<SourceDocument>> {
    return this.api
      .putWithETag<OperationData, { 200: DeferredExpenseRecognitionView }>(
        { url: '/api/deferred-expense-recognitions/{id}', path: { id }, body: recognitionRequest(content) },
        { ifMatch },
      )
      .pipe(map(mapBody(recognition)));
  }

  remove(id: string, ifMatch: string): Observable<unknown> {
    return this.api
      .delete<OperationData, { 204: void }>(
        { url: '/api/deferred-expense-recognitions/{id}', path: { id } },
        { ifMatch },
      )
      .pipe(map(() => true));
  }

  transition(id: string, action: SourceAction, body: object, key: string, ifMatch: string | null) {
    return this.api
      .postWithETag<OperationData, { 200: DeferredExpenseRecognitionView }>(
        { ...RECOGNITION[action], path: { id }, body },
        options(key, ifMatch),
      )
      .pipe(map(mapBody(recognition)));
  }

  history(id: string): Observable<DocumentHistoryEntry[]> {
    return this.api.get<OperationData, { 200: DocumentHistoryEntry[] }>({
      url: '/api/deferred-expense-recognitions/{id}/history',
      path: { id },
    });
  }
}

/** Chứng từ sinh ra thẻ: chứng từ ghi nhận của kế toán, hoặc hóa đơn mua, phiếu xuất dùng chung. */
function sourceOf(
  type: string,
  id: string | null,
  row: { sourceDocType: string | null; sourceDocId: string | null },
): Card['source'] {
  if (id !== null) {
    return { type, id };
  }
  return row.sourceDocType === null || row.sourceDocId === null
    ? null
    : { type: row.sourceDocType, id: row.sourceDocId };
}

const assetCard = (row: FixedAssetView): Card => ({
  id: row.id,
  code: row.code,
  name: row.name,
  orgUnitId: row.orgUnitId,
  status: row.status,
  total: row.originalCost,
  used: row.accumulatedDepreciation,
  remaining: row.netBookValue,
  months: row.usefulLifeMonths,
  start: row.inServiceDate,
  firstRun: row.depreciationStart,
  account: row.assetAccount,
  accumulatedAccount: row.accumulatedAccount,
  expenseAccount: row.expenseAccount,
  source: sourceOf('ASSET_ACQUISITION', row.acquisitionId, row),
  closedOn: row.disposedOn,
  disposalId: row.disposalId,
  cancelledOn: row.cancelledOn,
  cancelDocId: row.cancelDocId,
});

const expenseCard = (row: DeferredExpenseView): Card => ({
  id: row.id,
  code: row.code,
  name: row.name,
  orgUnitId: row.orgUnitId,
  status: row.status,
  total: row.totalAmount,
  used: row.allocatedAmount,
  remaining: row.remainingAmount,
  months: row.periods,
  start: row.allocationStart,
  firstRun: null,
  account: row.deferredAccount,
  accumulatedAccount: null,
  expenseAccount: row.expenseAccount,
  source: sourceOf('DEFERRED_EXPENSE_RECOGNITION', row.recognitionId, row),
  closedOn: row.endedOn,
  disposalId: row.disposalId,
  cancelledOn: row.cancelledOn,
  cancelDocId: row.cancelDocId,
});

const acquisition = ({
  assetCode,
  assetName,
  assetOrgUnitId,
  assetAccount,
  cost,
  usefulLifeMonths,
  inServiceDate,
  ...rest
}: AssetAcquisitionView): SourceDocument => ({
  ...rest,
  code: assetCode,
  name: assetName,
  cardOrgUnitId: assetOrgUnitId,
  account: assetAccount,
  amount: cost,
  months: usefulLifeMonths,
  start: inServiceDate,
});

const acquisitionRequest = ({
  code,
  name,
  cardOrgUnitId,
  account,
  accumulatedAccount,
  amount,
  months,
  start,
  ...rest
}: SourceContent): AssetAcquisitionWriteRequest => ({
  ...rest,
  assetCode: code,
  assetName: name,
  assetOrgUnitId: cardOrgUnitId,
  assetAccount: account,
  accumulatedAccount: accumulatedAccount ?? '',
  cost: amount,
  usefulLifeMonths: months,
  inServiceDate: start,
});

const recognition = ({
  cardCode,
  cardName,
  deferredAccount,
  periods,
  allocationStart,
  ...rest
}: DeferredExpenseRecognitionView): SourceDocument => ({
  ...rest,
  code: cardCode,
  name: cardName,
  account: deferredAccount,
  accumulatedAccount: null,
  months: periods,
  start: allocationStart,
});

/** Lõi từ chối trường lạ nên nêu đủ từng trường, không gửi kèm tài khoản hao mòn. */
const recognitionRequest = (content: SourceContent): DeferredExpenseRecognitionWriteRequest => ({
  orgUnitId: content.orgUnitId,
  docDate: content.docDate,
  supplierId: content.supplierId,
  invoiceNo: content.invoiceNo,
  invoiceDate: content.invoiceDate,
  cardCode: content.code,
  cardName: content.name,
  cardOrgUnitId: content.cardOrgUnitId,
  deferredAccount: content.account,
  expenseAccount: content.expenseAccount,
  vatAccount: content.vatAccount,
  amount: content.amount,
  vatAmount: content.vatAmount,
  periods: content.months,
  allocationStart: content.start,
  description: content.description,
});
