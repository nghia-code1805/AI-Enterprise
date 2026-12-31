import { inject } from '@angular/core';
import type { DocumentStatus } from '@api/generated';
import { isUuid } from '@core/documents';
import { noTransition } from '@core/records';
import { toListParams, withDocument, withPagedList, withRecord } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import { isIsoDate, recentRange } from '@shared/dates';
import { isDocumentStatus } from '@shared/document';
import { isKeyOf } from '@shared/records';
import { map } from 'rxjs';
import { Card, CARD, CARD_STATUS, CardChanges, CardRow, CardStatus, SourceContent, SourceDocument } from './card';
import { CardApi } from './card-api';

export interface CardFilter {
  q?: string;
  status?: CardStatus;
  orgUnitId?: string;
}

const isCardStatus = isKeyOf(CARD_STATUS);

export const CardListStore = signalStore(
  withPagedList<CardRow, CardFilter>(() => {
    const api = inject(CardApi);
    return {
      topic: api.cardTopic,
      defaultSort: 'code,asc',
      url: {
        filterKeys: ['q', 'status', 'orgUnitId'],
        sorts: [...inject(CARD).sorts],
        readFilter: ({ q, status, orgUnitId }) => ({
          ...(q === undefined ? {} : { q }),
          ...(status !== undefined && isCardStatus(status) ? { status } : {}),
          ...(isUuid(orgUnitId) ? { orgUnitId } : {}),
        }),
      },
      load: (query) => api.cards(toListParams(query)),
    };
  }),
);

export const CardStore = signalStore(
  withRecord<Card, CardChanges, never>(() => {
    const api = inject(CardApi);
    return {
      topic: api.cardTopic,
      load: (id) => api.card(id),
      save: (id, changes, ifMatch) => api.saveCard(id, changes, ifMatch),
      transition: noTransition,
    };
  }),
);

export interface SourceFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
  orgUnitId?: string;
  supplierId?: string;
}

export type SourceRow = SourceDocument & { kindText: string };

export const SourceListStore = signalStore(
  withPagedList<SourceRow, SourceFilter>(() => {
    const api = inject(CardApi);
    return {
      topic: api.sourceTopic,
      defaultSort: 'docDate,desc',
      url: {
        filterKeys: ['from', 'to', 'q', 'status', 'orgUnitId', 'supplierId'],
        sorts: ['docDate', 'docNo', 'createdAt'],
        readFilter: ({ from, to, q, status, orgUnitId, supplierId }) => {
          const range = recentRange();
          return {
            from: isIsoDate(from) ? from : range.from,
            to: isIsoDate(to) ? to : range.to,
            ...(q === undefined ? {} : { q }),
            ...(isDocumentStatus(status) ? { status } : {}),
            ...(isUuid(orgUnitId) ? { orgUnitId } : {}),
            ...(isUuid(supplierId) ? { supplierId } : {}),
          };
        },
      },
      load: (query) =>
        api
          .sources(toListParams(query))
          .pipe(
            map((page) => ({ ...page, items: page.items.map((row) => ({ ...row, kindText: reversalText(row) })) })),
          ),
    };
  }),
);

export const reversalText = (row: { reversalOfId: string | null; reversedById: string | null }): string =>
  row.reversalOfId !== null ? 'Phiếu đảo' : row.reversedById !== null ? 'Đã có phiếu đảo' : '';

/** Một chứng từ ghi nhận đang mở. Thao tác `reverse` trả về phiếu đảo vừa lập. */
export const SourceStore = signalStore(
  withDocument<SourceDocument, SourceContent, SourceContent, 'reverse'>(() => {
    const api = inject(CardApi);
    return {
      topic: api.sourceTopic,
      load: (id) => api.source(id),
      create: (content, key) => api.create(content, key),
      save: (id, content, ifMatch) => api.save(id, content, ifMatch),
      remove: (id, ifMatch) => api.remove(id, ifMatch),
      transition: (id, action, ifMatch, key, { comment, exceptionReason }) =>
        api.transition(
          id,
          action,
          action === 'approve'
            ? { comment, exceptionReason }
            : action === 'reverse'
              ? { docDate: null, reason: comment }
              : { comment },
          key,
          action === 'submit' || action === 'reverse' ? null : ifMatch,
        ),
    };
  }),
  withMethods((_store, api = inject(CardApi)) => ({ history: (id: string) => api.history(id) })),
);
