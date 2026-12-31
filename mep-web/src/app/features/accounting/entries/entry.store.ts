import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  JournalEntryDetailView,
  JournalEntryView,
  LedgerSource,
  PageResultJournalEntryView,
} from '@api/generated';
import { isUuid } from '@core/documents';
import { toListParams, withPagedList } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { isIsoDate, recentRange } from '@shared/dates';
import { workTypeLabel } from '@shared/document';
import { isKeyOf } from '@shared/records';
import { map, Observable } from 'rxjs';
import { LEDGER_SOURCE } from '../common/names';
import { isAccountCode } from '../vouchers/voucher.store';

export interface EntryFilter {
  from: string;
  to: string;
  q?: string;
  source?: LedgerSource;
  orgUnitId?: string;
  accountCode?: string;
}

export type EntryRow = JournalEntryView & { docText: string; sourceText: string };

const isLedgerSource = isKeyOf(LEDGER_SOURCE);

/** "Phiếu thu PT-2026-000012". */
export const sourceDocument = ({ sourceDocType, sourceDocNo }: JournalEntryView): string =>
  `${workTypeLabel(sourceDocType)} ${sourceDocNo ?? ''}`.trim();

export const EntryListStore = signalStore(
  withPagedList<EntryRow, EntryFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: 'acc.journal_entry',
      defaultSort: 'entryDate,desc',
      url: {
        filterKeys: ['from', 'to', 'q', 'source', 'orgUnitId', 'accountCode'],
        sorts: ['entryDate', 'createdAt'],
        readFilter: ({ from, to, q, source, orgUnitId, accountCode }) => {
          const range = recentRange();
          return {
            from: isIsoDate(from) ? from : range.from,
            to: isIsoDate(to) ? to : range.to,
            ...(q === undefined ? {} : { q }),
            ...(isLedgerSource(source) ? { source } : {}),
            ...(isUuid(orgUnitId) ? { orgUnitId } : {}),
            ...(isAccountCode(accountCode) ? { accountCode } : {}),
          };
        },
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PageResultJournalEntryView }>({
            url: '/api/journal-entries',
            query: toListParams(query),
          })
          .pipe(
            map((page) => ({
              ...page,
              items: page.items.map((entry) => ({
                ...entry,
                docText: sourceDocument(entry),
                sourceText: LEDGER_SOURCE[entry.sourceType],
              })),
            })),
          ),
    };
  }),
);

export const journalEntry = (api: ApiClient, id: string): Observable<JournalEntryDetailView> =>
  api.get<OperationData, { 200: JournalEntryDetailView }>({ url: '/api/journal-entries/{id}', path: { id } });
