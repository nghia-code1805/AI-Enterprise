import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type { IntegrationJobStatus, IntegrationJobView, PageResultIntegrationJobView } from '@api/generated';
import { toListParams, withPagedList } from '@core/state';
import { signalStore } from '@ngrx/signals';
import type { MepTagView } from '@ui';

/** Tình trạng của một việc gửi ra ngoài. `SENT` là đã gửi, chờ hệ thống ngoài trả kết quả. */
export const JOB_STATUS: Readonly<Record<IntegrationJobStatus, MepTagView>> = {
  PENDING: { label: 'Chờ gửi', tone: 'waiting' },
  SENDING: { label: 'Đang gửi', tone: 'info' },
  SENT: { label: 'Chờ kết quả', tone: 'info' },
  SUCCEEDED: { label: 'Xong', tone: 'good' },
  FAILED: { label: 'Lỗi', tone: 'bad' },
};

const isJobStatus = (value: string | undefined): value is IntegrationJobStatus =>
  value !== undefined && Object.hasOwn(JOB_STATUS, value);

export interface JobFilter {
  status?: IntegrationJobStatus;
}

/** Danh sách việc gửi ra hệ thống ngoài. Lõi không báo thay đổi của việc: trang có nút tải lại. */
export const IntegrationJobListStore = signalStore(
  withPagedList<IntegrationJobView, JobFilter>(() => {
    const api = inject(ApiClient);
    return {
      defaultSort: 'createdAt,desc',
      url: {
        filterKeys: ['status'],
        sorts: ['createdAt'],
        readFilter: ({ status }) => (isJobStatus(status) ? { status } : {}),
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultIntegrationJobView }>({
          url: '/api/integration-jobs',
          query: toListParams(query),
        }),
    };
  }),
);
