import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  PageResultPostingRuleSummaryView,
  PostingRuleCreateRequest,
  PostingRuleStatus,
  PostingRuleSummaryView,
  PostingRuleUpdateRequest,
  PostingRuleView,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { isKeyOf } from '@shared/records';
import type { MepTagView } from '@ui';
import { map } from 'rxjs';
import { EVENT_NAME, eventName, MIRRORED_EVENTS } from '../common/names';

const TOPIC = 'acc.posting_rule';

export const RULE_STATUS: Readonly<Record<PostingRuleStatus, MepTagView>> = {
  ACTIVE: { label: 'Đang dùng', tone: 'good' },
  INACTIVE: { label: 'Ngừng dùng', tone: 'neutral' },
};

/** Các loại sự kiện cần quy tắc, theo tên. */
export const RULE_EVENTS = Object.entries(EVENT_NAME)
  .filter(([code]) => !MIRRORED_EVENTS.has(code))
  .map(([value, name]) => ({ value, label: `${name} (${value})` }))
  .sort((a, b) => a.label.localeCompare(b.label, 'vi'));

export const isEventCode = isKeyOf(EVENT_NAME);

export interface RuleFilter {
  eventCode?: string;
}

export type RuleRow = PostingRuleSummaryView & { eventText: string };

export const PostingRuleListStore = signalStore(
  withPagedList<RuleRow, RuleFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'eventCode,asc',
      url: {
        filterKeys: ['eventCode'],
        sorts: ['eventCode', 'effectiveFrom'],
        readFilter: ({ eventCode }) => (isEventCode(eventCode) ? { eventCode } : {}),
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PageResultPostingRuleSummaryView }>({
            url: '/api/posting-rules',
            query: toListParams(query),
          })
          .pipe(
            map((page) => ({
              ...page,
              items: page.items.map((rule) => ({ ...rule, eventText: eventName(rule.eventCode) })),
            })),
          ),
    };
  }),
);

const ACTIONS = {
  deactivate: { url: '/api/posting-rules/{id}/deactivate' },
  reactivate: { url: '/api/posting-rules/{id}/reactivate' },
} as const;

export const PostingRuleStore = signalStore(
  withRecord<PostingRuleView, PostingRuleUpdateRequest, keyof typeof ACTIONS, PostingRuleCreateRequest>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: PostingRuleView }>({ url: '/api/posting-rules/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: PostingRuleView }>(
          { url: '/api/posting-rules', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: PostingRuleView }>(
          { url: '/api/posting-rules/{id}', path: { id }, body },
          { ifMatch },
        ),
      transition: (id, action, ifMatch, key) =>
        api.postWithETag<OperationData, { 200: PostingRuleView }>(
          { ...ACTIONS[action], path: { id } },
          { context: withIdempotencyKey(key), ...(ifMatch === null ? {} : { ifMatch }) },
        ),
    };
  }),
);
