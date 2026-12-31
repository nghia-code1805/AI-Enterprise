import { inject, Injectable } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  BankAutoMatchView,
  BankMatchStatus,
  BankMatchSuggestionView,
  BankStatementFilePreview,
  BankStatementLineView,
  BankStatementRequestBody,
  BankStatementRequestView,
  BankStatementView,
  PageResultBankStatementLineView,
  PageResultBankStatementRequestView,
  PageResultBankStatementView,
} from '@api/generated';
import { isUuid } from '@core/documents';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withPagedList } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { sheetContentType } from '@shared/files';
import { map, Observable, switchMap } from 'rxjs';

export const STATEMENT_TOPIC = 'fin.bank_statement';

export interface StatementFilter {
  cashAccountId?: string;
}

/** Một dòng của danh sách: `state` là đã xử lý hết hay chưa, `progress` là "41/45". */
export type StatementRow = BankStatementView & { state: 'DONE' | 'OPEN'; progress: string };

export const handled = ({ lineCount, unmatchedCount }: BankStatementView): string =>
  `${String(lineCount - unmatchedCount)}/${String(lineCount)}`;

export const StatementListStore = signalStore(
  withPagedList<StatementRow, StatementFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: STATEMENT_TOPIC,
      defaultSort: 'periodFrom,desc',
      url: {
        filterKeys: ['cashAccountId'],
        sorts: ['periodFrom', 'statementNo', 'createdAt'],
        readFilter: ({ cashAccountId }) => (isUuid(cashAccountId) ? { cashAccountId } : {}),
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PageResultBankStatementView }>({
            url: '/api/bank-statements',
            query: toListParams(query),
          })
          .pipe(
            map((page) => ({
              ...page,
              items: page.items.map((statement) => ({
                ...statement,
                state: statement.reconciled ? ('DONE' as const) : ('OPEN' as const),
                progress: handled(statement),
              })),
            })),
          ),
    };
  }),
);

export interface LineFilter {
  statementId: string;
  status: BankMatchStatus;
}

/** Số giao dịch mỗi trang của màn hình đối chiếu. */
export const LINES_PER_PAGE = 50;

/** Giao dịch của sao kê đang mở, theo tình trạng. */
export const StatementLineStore = signalStore(
  withPagedList<BankStatementLineView, LineFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: STATEMENT_TOPIC,
      defaultSort: 'lineNo,asc',
      defaultSize: LINES_PER_PAGE,
      load: ({ filter: { statementId, status }, page, size, sort }) =>
        api.get<OperationData, { 200: PageResultBankStatementLineView }>({
          url: '/api/bank-statements/{id}/lines',
          path: { id: statementId },
          query: { status, page, size, sort },
        }),
    };
  }),
);

export interface FileHeader {
  statementNo: string;
  periodFrom: string;
  periodTo: string;
  /** Chỉ gửi khi mẫu tệp không có cột số dư. */
  openingBalance: string | null;
  closingBalance: string | null;
}

/** Nội dung tệp đã đọc vào bộ nhớ: đọc thử và nạp thật dùng đúng một bản. */
export interface StatementFile {
  name: string;
  content: ArrayBuffer;
}

/** Các lời gọi của sao kê không thuộc một danh sách. */
@Injectable({ providedIn: 'root' })
export class BankStatements {
  private readonly api = inject(ApiClient);

  get(id: string): Observable<BankStatementView> {
    return this.api.get<OperationData, { 200: BankStatementView }>({ url: '/api/bank-statements/{id}', path: { id } });
  }

  preview(cashAccountId: string, file: StatementFile, key: string): Observable<BankStatementFilePreview> {
    return this.api.upload<OperationData, { 200: BankStatementFilePreview }>(
      { url: '/api/bank-statements/file-preview', query: { cashAccountId } },
      file.content,
      sheetContentType(file.name),
      { context: withIdempotencyKey(key) },
    );
  }

  importFile(
    cashAccountId: string,
    header: FileHeader,
    file: StatementFile,
    key: string,
  ): Observable<BankStatementView> {
    return this.api.upload<OperationData, { 201: BankStatementView }>(
      { url: '/api/bank-statements/from-file', query: { cashAccountId, ...header } },
      file.content,
      sheetContentType(file.name),
      { context: withIdempotencyKey(key) },
    );
  }

  autoMatch(id: string, key: string): Observable<BankAutoMatchView> {
    return this.api.post<OperationData, { 200: BankAutoMatchView }>(
      { url: '/api/bank-statements/{id}/auto-match', path: { id } },
      { context: withIdempotencyKey(key) },
    );
  }

  suggestions({ id: lineId, statementId: id }: BankStatementLineView): Observable<BankMatchSuggestionView[]> {
    return this.api.get<OperationData, { 200: BankMatchSuggestionView[] }>({
      url: '/api/bank-statements/{id}/lines/{lineId}/suggestions',
      path: { id, lineId },
    });
  }

  match(line: BankStatementLineView, docId: string, key: string): Observable<BankStatementLineView> {
    return this.change(line, { url: '/api/bank-statements/{id}/lines/{lineId}/match', body: { docId } }, key);
  }

  ignore(line: BankStatementLineView, reason: string, key: string): Observable<BankStatementLineView> {
    return this.change(line, { url: '/api/bank-statements/{id}/lines/{lineId}/ignore', body: { reason } }, key);
  }

  reset(line: BankStatementLineView, key: string): Observable<BankStatementLineView> {
    return this.change(line, { url: '/api/bank-statements/{id}/lines/{lineId}/reset' }, key);
  }

  requests(page: { page: number; size: number }): Observable<PageResultBankStatementRequestView> {
    return this.api.get<OperationData, { 200: PageResultBankStatementRequestView }>({
      url: '/api/bank-statement-requests',
      query: page,
    });
  }

  fetchFromBank(body: BankStatementRequestBody, key: string): Observable<BankStatementRequestView> {
    return this.api.post<OperationData, { 202: BankStatementRequestView }>(
      { url: '/api/bank-statement-requests', body },
      { context: withIdempotencyKey(key) },
    );
  }

  /** Danh sách không mang phiên bản của dòng, nên `ETag` lấy ngay trước lúc gửi (như `RowCommands`): nội dung giao dịch không đổi được. */
  private change(
    { id: lineId, statementId: id }: BankStatementLineView,
    request: { url: string; body?: object },
    key: string,
  ): Observable<BankStatementLineView> {
    const path = { id, lineId };
    return this.api
      .getWithETag<OperationData, { 200: BankStatementLineView }>({
        url: '/api/bank-statements/{id}/lines/{lineId}',
        path,
      })
      .pipe(
        switchMap(({ etag }) =>
          this.api.post<OperationData, { 200: BankStatementLineView }>(
            { ...request, path },
            { context: withIdempotencyKey(key), ifMatch: etag },
          ),
        ),
      );
  }
}
