import { ChangeDetectionStrategy, Component, computed, effect, inject } from '@angular/core';
import type { Entry } from '@api/generated';
import { workLink, workTypeLabel } from '@shared/document';
import { LabelStore } from '@shared/labels';
import { MepColumn, MepDataTable } from '@ui';
import { ExceptionFilterBar } from './exception-filter';
import { DocumentExceptionStore } from './exception.store';

interface ExceptionRow {
  id: string;
  document: string;
  approverId: string;
  did: string;
  reason: string;
  approvedAt: string;
  link: string | null;
}

/** Việc người duyệt đã làm trên chứng từ trước đó (`DocumentAction` của lõi). */
const DID: Readonly<Record<string, string>> = {
  EDIT: 'Đã sửa chứng từ',
  SUBMIT: 'Đã gửi duyệt',
  RETURN: 'Đã trả về nháp',
};

/** Các chứng từ được duyệt bằng ngoại lệ của Giám đốc. */
@Component({
  selector: 'mep-document-exceptions',
  imports: [ExceptionFilterBar, MepDataTable],
  providers: [DocumentExceptionStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <p class="mep-muted">Các chứng từ mà người duyệt cũng là người đã sửa, gửi duyệt hoặc trả về.</p>
    <mep-exception-filter
      personLabel="Người duyệt"
      [filter]="store.filter()"
      (filterChange)="store.setFilter($event)"
    />
    <mep-data-table
      label="Ngoại lệ lúc duyệt chứng từ"
      emptyText="Chưa có lần nào."
      [columns]="columns"
      [rows]="rows()"
      [totalItems]="store.totalItems()"
      [page]="store.page()"
      [size]="store.size()"
      [sort]="store.sort()"
      [loading]="store.loading()"
      [rowLink]="linkOf"
      [filtered]="filtered()"
      [error]="store.error()?.detail ?? null"
      (pageChange)="store.setPage($event.page, $event.size)"
      (sortChange)="store.setSort($event)"
      (retry)="store.reload()"
      (clearFilter)="store.setFilter({})"
    />
  `,
})
export class DocumentExceptions {
  protected readonly store = inject(DocumentExceptionStore);
  private readonly labels = inject(LabelStore);

  protected readonly filtered = computed(() => Object.keys(this.store.filter()).length > 0);
  protected readonly columns: readonly MepColumn<ExceptionRow>[] = [
    { field: 'document', header: 'Chứng từ' },
    { field: 'approvedAt', header: 'Duyệt lúc', type: 'date', dateMode: 'datetime', sortable: true },
    { field: 'approverId', header: 'Người duyệt', type: 'ref', refKind: 'USER' },
    { field: 'did', header: 'Vì sao là ngoại lệ' },
    { field: 'reason', header: 'Lý do' },
  ];
  protected readonly rows = computed<readonly ExceptionRow[]>(() =>
    this.store.items().map((entry) => ({
      id: entry.id,
      document: this.describe(entry),
      approverId: entry.approverId,
      did: entry.conflicts
        .split(',')
        .map((action) => DID[action] ?? action)
        .join(', '),
      reason: entry.reason,
      approvedAt: entry.approvedAt,
      link: workLink({ type: entry.documentType, id: entry.documentId, party: null })?.path ?? null,
    })),
  );
  protected readonly linkOf = ({ link }: ExceptionRow): string | null => link;

  constructor() {
    this.store.load();
    effect(() => {
      for (const { documentId } of this.store.items()) {
        this.labels.request('DOCUMENT', documentId);
      }
    });
  }

  /** `Đơn bán DBH-2026-000123`; chứng từ còn cấp duyệt sau thì chưa có số. */
  private describe({ documentType, documentId }: Entry): string {
    const label = this.labels.label('DOCUMENT', documentId)();
    const number = label === undefined ? '…' : (label?.code ?? '(chưa có số)');
    return `${workTypeLabel(documentType)} ${number}`;
  }
}
