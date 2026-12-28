import { ChangeDetectionStrategy, Component, computed, effect, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { AssignmentView } from '@api/generated';
import { SessionStore } from '@core/session';
import { LabelStore } from '@shared/labels';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDataTable, MepFilterBar, MepLookup, MepPageHeader, MepSelect } from '@ui';
import { isKeyOf, statusOptions, USER_STATUS } from '../common/names';
import { UserFilter, UserListStore } from './user.store';

interface UserRow {
  id: string;
  displayName: string;
  status: string;
  roles: string;
}

/** Danh sách người dùng: ai, giữ vai trò gì, ở đâu. */
@Component({
  selector: 'mep-users-page',
  imports: [FormsModule, MepDataTable, MepFilterBar, MepLookup, MepPageHeader, MepSelect, RouterLink],
  providers: [UserListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Người dùng">
      <ng-container actions>
        @if (canRequest()) {
          <a class="mep-button" routerLink="/platform/account-requests/new">Thêm người dùng</a>
        }
      </ng-container>
    </mep-page-header>
    <mep-filter-bar
      placeholder="Tìm theo tên"
      [search]="store.filter().q ?? null"
      [active]="filtered()"
      (searchChange)="change({ q: $event ?? undefined })"
      (cleared)="store.setFilter({})"
    >
      <mep-select
        ariaLabel="Trạng thái"
        emptyLabel="Mọi trạng thái"
        [options]="statuses"
        [ngModel]="store.filter().status ?? null"
        (ngModelChange)="setStatus($event)"
      />
      @if (seesRoles()) {
        <mep-lookup
          class="mep-role-filter"
          ariaLabel="Vai trò"
          placeholder="Mọi vai trò"
          [compact]="true"
          [search]="lookups.roles"
          [resolve]="resolveRole"
          [ngModel]="store.filter().roleId ?? null"
          (ngModelChange)="setRole($event)"
        />
        <label>
          <input
            type="checkbox"
            [checked]="store.filter().withoutRole === 'true'"
            (change)="setWithoutRole($any($event.target).checked)"
          />
          Chưa có vai trò
        </label>
      }
    </mep-filter-bar>
    <mep-data-table
      label="Người dùng"
      emptyText="Chưa có người dùng nào."
      [columns]="columns()"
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
  styles: `
    .mep-role-filter {
      width: 16rem;
    }
  `,
})
export class UsersPage {
  protected readonly store = inject(UserListStore);
  protected readonly lookups = inject(Lookups);
  private readonly labels = inject(LabelStore);
  private readonly session = inject(SessionStore);

  protected readonly statuses = statusOptions(USER_STATUS);
  protected readonly resolveRole = this.lookups.resolve('ROLE');
  protected readonly canRequest = computed(() => this.session.can('platform.account-request:create'));
  /** Lõi không trả vai trò và không cho lọc theo vai trò khi thiếu quyền này. */
  protected readonly seesRoles = computed(() => this.session.can('platform.user-role:read'));
  protected readonly filtered = computed(() => Object.keys(this.store.filter()).length > 0);
  protected readonly columns = computed<readonly MepColumn<UserRow>[]>(() => [
    { field: 'displayName', header: 'Tên', sortable: true },
    ...(this.seesRoles() ? [{ field: 'roles', header: 'Vai trò' } as const] : []),
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: USER_STATUS },
  ]);
  protected readonly rows = computed<readonly UserRow[]>(() =>
    this.store.items().map(({ id, displayName, status, roles }) => ({
      id,
      displayName,
      status,
      roles: roles === null ? '' : roles.length === 0 ? 'Chưa có vai trò' : this.describe(roles),
    })),
  );
  protected readonly linkOf = (row: UserRow): string => `/platform/users/${row.id}`;

  constructor() {
    this.store.load();
    effect(() => {
      for (const { roles } of this.store.items()) {
        for (const { orgUnitId } of roles ?? []) {
          if (orgUnitId !== null) {
            this.labels.request('ORG_UNIT', orgUnitId);
          }
        }
      }
    });
  }

  protected setStatus(value: string | null): void {
    this.change({ status: isStatus(value) ? value : undefined });
  }

  protected setRole(roleId: string | null): void {
    if (roleId !== (this.store.filter().roleId ?? null)) {
      this.change({ roleId: roleId ?? undefined, withoutRole: undefined });
    }
  }

  protected setWithoutRole(checked: boolean): void {
    this.change({ withoutRole: checked ? 'true' : undefined, roleId: undefined });
  }

  protected change(change: { [K in keyof UserFilter]?: UserFilter[K] | undefined }): void {
    const next = Object.entries({ ...this.store.filter(), ...change }).filter(([, value]) => value !== undefined);
    this.store.setFilter(Object.fromEntries(next));
  }

  private describe(roles: readonly AssignmentView[]): string {
    return roles
      .map(({ roleName, orgUnitId }) => {
        if (orgUnitId === null) {
          return roleName;
        }
        return `${roleName} · ${this.labels.label('ORG_UNIT', orgUnitId)()?.name ?? '…'}`;
      })
      .join(', ');
  }
}

const isStatus = isKeyOf(USER_STATUS);
