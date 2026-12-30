import { ChangeDetectionStrategy, Component, computed, effect, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import type { IntegrationJobStatus, IntegrationJobView } from '@api/generated';
import { workLink, workTypeLabel } from '@shared/document';
import { LabelStore } from '@shared/labels';
import { MepColumn, MepDataTable, MepPageHeader, MepSelect } from '@ui';
import { IntegrationJobListStore, JOB_STATUS } from './integration-job.store';

const JOB_TYPES: Readonly<Record<string, string>> = {
  EINVOICE_ISSUE: 'Phát hành hóa đơn',
  EINVOICE_ADJUST: 'Phát hành hóa đơn điều chỉnh',
  EINVOICE_REPLACE: 'Phát hành hóa đơn thay thế',
  BANK_STATEMENT_FETCH: 'Lấy sao kê ngân hàng',
};
/** Việc của hóa đơn điện tử luôn có chứng từ mở được; việc lấy sao kê thì không. */
const isDocument = ({ jobType }: IntegrationJobView): boolean => jobType.startsWith('EINVOICE_');

type JobRow = IntegrationJobView & { typeText: string; document: string; retryAt: string | null };

/** Các việc gửi ra hệ thống ngoài: xem việc nào đang chờ, việc nào lỗi. Gửi lại hay hủy làm ở trang của chứng từ. */
@Component({
  selector: 'mep-integration-jobs-page',
  imports: [FormsModule, MepDataTable, MepPageHeader, MepSelect],
  providers: [IntegrationJobListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Việc gửi hệ thống ngoài">
      <p>
        Hệ thống tự gửi và tự thử lại. Việc lỗi thì mở chứng từ để gửi lại hoặc hủy; đừng lập chứng từ mới khi chưa rõ
        kết quả.
      </p>
    </mep-page-header>
    <p class="mep-status-filter">
      <mep-select
        ariaLabel="Tình trạng"
        emptyLabel="Mọi tình trạng"
        [options]="statuses"
        [ngModel]="store.filter().status ?? null"
        (ngModelChange)="setStatus($event)"
      />
      <button type="button" class="mep-link-button" (click)="store.reload()">Làm mới</button>
    </p>
    <mep-data-table
      label="Việc gửi hệ thống ngoài"
      emptyText="Chưa có việc nào."
      [columns]="columns"
      [rows]="rows()"
      [totalItems]="store.totalItems()"
      [page]="store.page()"
      [size]="store.size()"
      [sort]="store.sort()"
      [loading]="store.loading()"
      [rowLink]="linkOf"
      [filtered]="store.filter().status !== undefined"
      [error]="store.error()?.detail ?? null"
      (pageChange)="store.setPage($event.page, $event.size)"
      (sortChange)="store.setSort($event)"
      (retry)="store.reload()"
      (clearFilter)="store.setFilter({})"
    />
  `,
  styles: `
    .mep-status-filter {
      display: flex;
      gap: 1rem;
      max-width: 24rem;
    }
  `,
})
export class IntegrationJobsPage {
  protected readonly store = inject(IntegrationJobListStore);
  private readonly labels = inject(LabelStore);

  protected readonly statuses = Object.entries(JOB_STATUS).map(([value, { label }]) => ({ value, label }));
  protected readonly columns: readonly MepColumn<JobRow>[] = [
    { field: 'createdAt', header: 'Tạo lúc', type: 'date', dateMode: 'datetime', sortable: true },
    { field: 'typeText', header: 'Việc' },
    { field: 'document', header: 'Chứng từ' },
    { field: 'status', header: 'Tình trạng', type: 'tag', tags: JOB_STATUS },
    { field: 'attempts', header: 'Số lần gửi' },
    { field: 'retryAt', header: 'Gửi tiếp lúc', type: 'date', dateMode: 'datetime' },
    { field: 'lastError', header: 'Lỗi gần nhất' },
  ];
  protected readonly rows = computed<readonly JobRow[]>(() =>
    this.store.items().map((job) => ({
      ...job,
      typeText: JOB_TYPES[job.jobType] ?? job.jobType,
      document: isDocument(job) ? this.describe(job) : '—',
      retryAt: job.status === 'PENDING' ? job.nextAttemptAt : null,
    })),
  );
  protected readonly linkOf = (job: JobRow): string | null =>
    workLink({ type: job.sourceDocType, id: job.sourceDocId, party: null })?.path ?? null;

  constructor() {
    this.store.load();
    effect(() => {
      for (const job of this.store.items().filter(isDocument)) {
        this.labels.request('DOCUMENT', job.sourceDocId);
      }
    });
  }

  protected setStatus(status: IntegrationJobStatus | null): void {
    this.store.setFilter(status === null ? {} : { status });
  }

  private describe({ sourceDocType, sourceDocId }: IntegrationJobView): string {
    const label = this.labels.label('DOCUMENT', sourceDocId)();
    return `${workTypeLabel(sourceDocType)} ${label === undefined ? '…' : (label?.code ?? '(chưa có số)')}`;
  }
}
