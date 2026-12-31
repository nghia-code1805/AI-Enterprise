import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  PageResultPostingEventSummaryView,
  PostingEventStatus,
  PostingEventSummaryView,
  PostingEventView,
} from '@api/generated';
import { isUuid } from '@core/documents';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { isKeyOf } from '@shared/records';
import type { MepTagView } from '@ui';
import { throwError } from 'rxjs';
import { EVENT_NAME } from '../common/names';

const TOPIC = 'acc.posting_event';

export const EVENT_STATUS: Readonly<Record<PostingEventStatus, MepTagView>> = {
  ERROR: { label: 'Chưa vào sổ', tone: 'bad' },
  POSTED: { label: 'Đã vào sổ', tone: 'good' },
  IGNORED: { label: 'Đã bỏ qua', tone: 'neutral' },
};

/** `ALL` là mọi tình trạng; không nêu là chỉ những sự kiện còn lỗi, việc phải làm. */
export type EventState = Exclude<PostingEventStatus, 'ERROR'> | 'ALL';

export interface EventFilter {
  q?: string;
  state?: EventState;
  eventCode?: string;
  documentId?: string;
}

const isEventCode = isKeyOf(EVENT_NAME);
export const isEventState = (value: string | null | undefined): value is EventState =>
  value === 'POSTED' || value === 'IGNORED' || value === 'ALL';

export const PostingEventListStore = signalStore(
  withPagedList<PostingEventSummaryView, EventFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'createdAt,desc',
      url: {
        filterKeys: ['q', 'state', 'eventCode', 'documentId'],
        sorts: ['createdAt', 'docDate'],
        readFilter: ({ q, state, eventCode, documentId }) => ({
          ...(q === undefined ? {} : { q }),
          ...(isEventState(state) ? { state } : {}),
          ...(isEventCode(eventCode) ? { eventCode } : {}),
          ...(isUuid(documentId) ? { documentId } : {}),
        }),
      },
      load: ({ filter: { state, ...filter }, ...query }) =>
        api.get<OperationData, { 200: PageResultPostingEventSummaryView }>({
          url: '/api/posting-events',
          query: toListParams({
            ...query,
            filter: state === 'ALL' ? filter : { ...filter, status: state ?? 'ERROR' },
          }),
        }),
    };
  }),
);

const ACTIONS = {
  retry: { url: '/api/posting-events/{id}/retry' },
  ignore: { url: '/api/posting-events/{id}/ignore' },
} as const;

/** Một sự kiện: chạy lại hoặc bỏ qua. Chạy lại mà vẫn lỗi thì lõi trả 200 kèm lý do mới. */
export const PostingEventStore = signalStore(
  withRecord<PostingEventView, never, 'retry' | 'ignore', never>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: PostingEventView }>({ url: '/api/posting-events/{id}', path: { id } }),
      save: () => throwError(() => new Error('Sự kiện hạch toán không sửa được.')),
      transition: (id, action, ifMatch, key, { comment }) =>
        api.postWithETag<OperationData, { 200: PostingEventView }>(
          { ...ACTIONS[action], path: { id }, ...(action === 'ignore' ? { body: { reason: comment } } : {}) },
          { context: withIdempotencyKey(key), ...(ifMatch === null ? {} : { ifMatch }) },
        ),
    };
  }),
);
