import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { LabelStore } from '@shared/labels';
import { MepColumn, MepDataTable, MepPageHeader, MepSelect } from '@ui';
import { REQUEST_STATUS, REQUEST_TYPE, statusOptions } from '../common/names';
import { AccountRequestListStore, isRequestStatus } from './account-request.store';

interface RequestRow {
  id: string;
  who: string;
  type: string;
  createdAt: string | null;
  status: string;
  note: string | null;
}

/** Các yêu cầu tạo, khóa, mở lại tài khoản đã gửi đội vận hành MEP, và kết quả. */
@Component({
  selector: 'mep-account-requests-page',
  imports: [FormsModule, MepDataTable, MepPageHeader, MepSelect, RouterLink],
  providers: [AccountRequestListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Yêu cầu tài khoản">
      <ng-container actions>
        @if (canRequest()) {
          <a class="mep-button" routerLink="/platform/account-requests/new">Thêm người dùng</a>
        }
      </ng-container>
      <p>Đội vận hành MEP xử lý trong ngày. Tạo xong thì người đó hiện ở “Người dùng” để bạn giao vai trò.</p>
    </mep-page-header>
    <p class="mep-status-filter">
      <mep-select
        ariaLabel="Trạng thái"
        emptyLabel="Mọi trạng thái"
        [options]="statuses"
        [ngModel]="store.filter().status ?? null"
        (ngModelChange)="setStatus($event)"
      />
      <button type="button" class="mep-link-button" (click)="store.reload()">Làm mới</button>
    </p>
    <mep-data-table
      label="Yêu cầu tài khoản"
      emptyText="Chưa có yêu cầu nào."
      [columns]="columns"
      [rows]="rows()"
      [totalItems]="store.totalItems()"
      [page]="store.page()"
      [size]="store.size()"
      [sort]="store.sort()"
      [loading]="store.loading()"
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
export class AccountRequestsPage {
  protected readonly store = inject(AccountRequestListStore);
  private readonly labels = inject(LabelStore);
  private readonly session = inject(SessionStore);

  protected readonly statuses = statusOptions(REQUEST_STATUS);
  protected readonly canRequest = computed(() => this.session.can('platform.account-request:create'));
  protected readonly columns: readonly MepColumn<RequestRow>[] = [
    { field: 'who', header: 'Người dùng' },
    { field: 'type', header: 'Việc' },
    { field: 'createdAt', header: 'Gửi lúc', type: 'date', dateMode: 'datetime', sortable: true },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: REQUEST_STATUS, sortable: true },
    { field: 'note', header: 'Ghi chú' },
  ];
  protected readonly rows = computed<readonly RequestRow[]>(() =>
    this.store.items().map((row) => ({
      id: row.id,
      who: row.userId === null ? `${row.displayName ?? ''} (${row.username ?? ''})` : this.nameOf(row.userId),
      type: REQUEST_TYPE[row.requestType],
      createdAt: row.createdAt,
      status: row.status,
      note:
        row.rejectReason ??
        (row.requestType === 'CREATE_USER' && row.status === 'DONE' && !row.provisioned
          ? 'Sắp hiện ở danh sách người dùng'
          : null),
    })),
  );

  constructor() {
    this.store.load();
  }

  protected setStatus(value: string | null): void {
    this.store.setFilter(isRequestStatus(value) ? { status: value } : {});
  }

  /** Yêu cầu khóa, mở lại chỉ mang id hồ sơ. */
  private nameOf(userId: string): string {
    this.labels.request('USER', userId);
    return this.labels.label('USER', userId)()?.name ?? '…';
  }
}
