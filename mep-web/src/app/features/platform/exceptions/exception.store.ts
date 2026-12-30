import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type { DutyExceptionEntry, Entry, PageResultDutyExceptionEntry, PageResultEntry } from '@api/generated';
import { ListQuery, toListParams, withPagedList } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { isIsoDate, vietnamDayStart } from '@shared/dates';

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

/** Bộ lọc chung của hai báo cáo: khoảng ngày (tính cả hai đầu) và một người. */
export interface ExceptionFilter {
  from?: string;
  to?: string;
  person?: string;
}

const url = {
  filterKeys: ['from', 'to', 'person'] as const,
  sorts: ['approvedAt'],
  readFilter: ({ from, to, person }: Readonly<Partial<Record<keyof ExceptionFilter, string>>>): ExceptionFilter => ({
    ...(isIsoDate(from) ? { from } : {}),
    ...(isIsoDate(to) ? { to } : {}),
    ...(person !== undefined && UUID.test(person) ? { person } : {}),
  }),
};

/** Lõi lọc theo thời điểm, đầu cuối không tính: ngày cuối đổi thành đầu ngày kế tiếp. */
function params(query: ListQuery<ExceptionFilter>, personParam: string): Record<string, unknown> {
  const { from, to, person } = query.filter;
  return toListParams({
    ...query,
    filter: {
      ...(from === undefined ? {} : { from: vietnamDayStart(from) }),
      ...(to === undefined ? {} : { to: vietnamDayStart(to, 1) }),
      ...(person === undefined ? {} : { [personParam]: person }),
    },
  });
}

/** Các lần duyệt chứng từ bằng ngoại lệ của Giám đốc. */
export const DocumentExceptionStore = signalStore(
  withPagedList<Entry, ExceptionFilter>(() => {
    const api = inject(ApiClient);
    return {
      defaultSort: 'approvedAt,desc',
      url,
      load: (query) =>
        api.get<OperationData, { 200: PageResultEntry }>({
          url: '/api/separation-exceptions',
          query: params(query, 'approverId'),
        }),
    };
  }),
);

/** Các lần cho một người giữ cả hai phía của việc cần tách. */
export const DutyExceptionStore = signalStore(
  withPagedList<DutyExceptionEntry, ExceptionFilter>(() => {
    const api = inject(ApiClient);
    return {
      defaultSort: 'approvedAt,desc',
      url,
      load: (query) =>
        api.get<OperationData, { 200: PageResultDutyExceptionEntry }>({
          url: '/api/duty-exceptions',
          query: params(query, 'userId'),
        }),
    };
  }),
);
