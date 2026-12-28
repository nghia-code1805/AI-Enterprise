import { ChangeDetectionStrategy, Component, computed, effect, inject, input, untracked } from '@angular/core';
import { LabelStore } from '@shared/labels';
import { MepColumn, MepDataTable } from '@ui';
import { USER_STATUS } from '../common/names';
import { RoleHolderStore } from './role.store';

interface HolderRow {
  id: string;
  displayName: string;
  where: string;
  status: string;
}

/** Thẻ "Người đang giữ": ai giữ vai trò này, có hiệu lực ở đâu. */
@Component({
  selector: 'mep-role-holders-tab',
  imports: [MepDataTable],
  providers: [RoleHolderStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-data-table
      label="Người đang giữ vai trò"
      emptyText="Chưa giao cho ai. Mở “Người dùng”, chọn một người rồi bấm “Giao vai trò”."
      [columns]="columns"
      [rows]="rows()"
      [totalItems]="store.totalItems()"
      [page]="store.page()"
      [size]="store.size()"
      [sort]="store.sort()"
      [loading]="store.loading()"
      [rowLink]="linkOf"
      [error]="store.error()?.detail ?? null"
      (pageChange)="store.setPage($event.page, $event.size)"
      (sortChange)="store.setSort($event)"
      (retry)="store.reload()"
    />
  `,
})
export class RoleHoldersTab {
  readonly roleId = input.required<string>();

  protected readonly store = inject(RoleHolderStore);
  private readonly labels = inject(LabelStore);

  protected readonly columns: readonly MepColumn<HolderRow>[] = [
    { field: 'displayName', header: 'Tên', sortable: true },
    { field: 'where', header: 'Có hiệu lực ở' },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: USER_STATUS },
  ];
  /** Các đơn vị nơi từng người giữ đúng vai trò này; `null` là toàn doanh nghiệp. */
  private readonly holders = computed(() =>
    this.store.items().map(({ roles, ...user }) => ({
      ...user,
      units: (roles ?? []).filter(({ roleId }) => roleId === this.roleId()).map(({ orgUnitId }) => orgUnitId),
    })),
  );
  protected readonly rows = computed<readonly HolderRow[]>(() =>
    this.holders().map(({ id, displayName, status, units }) => ({
      id,
      displayName,
      status,
      where: units
        .map((unit) => (unit === null ? 'Toàn doanh nghiệp' : (this.labels.label('ORG_UNIT', unit)()?.name ?? '…')))
        .join(', '),
    })),
  );
  protected readonly linkOf = (row: HolderRow): string => `/platform/users/${row.id}`;

  constructor() {
    effect(() => {
      const roleId = this.roleId();
      untracked(() => {
        this.store.setFilter({ roleId });
      });
    });
    effect(() => {
      for (const unit of this.holders().flatMap(({ units }) => units)) {
        if (unit !== null) {
          this.labels.request('ORG_UNIT', unit);
        }
      }
    });
  }
}
