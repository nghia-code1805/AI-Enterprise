import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { RoleSummary } from '@api/generated';
import { SessionStore } from '@core/session';
import { MepColumn, MepDataTable, MepFilterBar, MepPageHeader } from '@ui';
import { RoleListStore } from './role.store';

/** Danh sách vai trò. */
@Component({
  selector: 'mep-roles-page',
  imports: [MepDataTable, MepFilterBar, MepPageHeader, RouterLink],
  providers: [RoleListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Vai trò">
      <ng-container actions>
        @if (canCreate()) {
          <a class="mep-button" routerLink="/platform/roles/new">Thêm vai trò</a>
        }
      </ng-container>
      <p>Mỗi vai trò là một nhóm quyền, giao cho từng người ở toàn doanh nghiệp hoặc ở một đơn vị.</p>
    </mep-page-header>
    <mep-filter-bar
      placeholder="Tìm theo tên, mô tả"
      [search]="store.filter().q ?? null"
      [active]="filtered()"
      (searchChange)="store.setFilter($event === null ? {} : { q: $event })"
      (cleared)="store.setFilter({})"
    />
    <mep-data-table
      label="Vai trò"
      emptyText="Chưa có vai trò nào."
      [columns]="columns"
      [rows]="store.items()"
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
export class RolesPage {
  protected readonly store = inject(RoleListStore);
  private readonly session = inject(SessionStore);

  protected readonly canCreate = computed(() => this.session.can('platform.role:create'));
  protected readonly filtered = computed(() => this.store.filter().q !== undefined);
  protected readonly columns: readonly MepColumn<RoleSummary>[] = [
    { field: 'name', header: 'Tên', sortable: true },
    { field: 'description', header: 'Mô tả' },
    { field: 'holders', header: 'Người đang giữ' },
  ];
  protected readonly linkOf = (row: RoleSummary): string => `/platform/roles/${row.id}`;

  constructor() {
    this.store.load();
  }
}
