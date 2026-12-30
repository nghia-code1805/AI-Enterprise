import { ChangeDetectionStrategy, Component, computed, effect, inject } from '@angular/core';
import { SessionStore } from '@core/session';
import { LabelStore } from '@shared/labels';
import { MepColumn, MepDataTable, MepTagView } from '@ui';
import { ExceptionFilterBar } from './exception-filter';
import { DutyExceptionStore } from './exception.store';

interface DutyRow {
  id: string;
  userId: string;
  who: string;
  pairTitle: string;
  approvedAt: string;
  approvedBy: string;
  reason: string;
  state: 'ACTIVE' | 'ENDED';
}

const STATE: Readonly<Record<DutyRow['state'], MepTagView>> = {
  ACTIVE: { label: 'Còn hiệu lực', tone: 'waiting' },
  ENDED: { label: 'Đã hết', tone: 'neutral' },
};

/** Các lần Giám đốc cho một người giữ cả hai phía của việc cần tách cho hai người. */
@Component({
  selector: 'mep-duty-exceptions',
  imports: [ExceptionFilterBar, MepDataTable],
  providers: [DutyExceptionStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <p class="mep-muted">
      Các lần Giám đốc cho một người giữ cả hai phía của việc cần tách cho hai người. Thu hồi vai trò thì ngoại lệ hết
      hiệu lực.
    </p>
    <mep-exception-filter
      personLabel="Người giữ vai trò"
      [filter]="store.filter()"
      (filterChange)="store.setFilter($event)"
    />
    <mep-data-table
      label="Ngoại lệ lúc giao vai trò"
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
export class DutyExceptions {
  protected readonly store = inject(DutyExceptionStore);
  private readonly labels = inject(LabelStore);
  private readonly session = inject(SessionStore);

  protected readonly filtered = computed(() => Object.keys(this.store.filter()).length > 0);
  protected readonly columns: readonly MepColumn<DutyRow>[] = [
    { field: 'who', header: 'Người giữ vai trò' },
    { field: 'pairTitle', header: 'Việc cần tách' },
    { field: 'approvedAt', header: 'Cho phép lúc', type: 'date', dateMode: 'datetime', sortable: true },
    { field: 'approvedBy', header: 'Người cho phép', type: 'ref', refKind: 'USER' },
    { field: 'reason', header: 'Lý do' },
    { field: 'state', header: 'Trạng thái', type: 'tag', tags: STATE },
  ];
  protected readonly rows = computed<readonly DutyRow[]>(() =>
    this.store.items().map(({ id, userId, pairTitle, approvedAt, approvedBy, reason, active }) => ({
      id,
      userId,
      who: this.labels.label('USER', userId)()?.name ?? '…',
      pairTitle,
      approvedAt,
      approvedBy,
      reason,
      state: active ? 'ACTIVE' : 'ENDED',
    })),
  );
  protected readonly linkOf = ({ userId }: DutyRow): string | null =>
    this.session.can('platform.user:read') ? `/platform/users/${userId}` : null;

  constructor() {
    this.store.load();
    effect(() => {
      for (const { userId } of this.store.items()) {
        this.labels.request('USER', userId);
      }
    });
  }
}
