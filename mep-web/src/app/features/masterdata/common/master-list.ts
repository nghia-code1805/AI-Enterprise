import { ChangeDetectionStrategy, Component, computed, inject, input, Signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { ApiError } from '@core/errors';
import { SessionStore } from '@core/session';
import { MepColumn, MepDataTable, MepFilterBar, MepOption, MepPageHeader, MepSelect } from '@ui';
import { MASTER_STATUS_OPTIONS } from './master-status';

/** Bộ lọc của trang danh sách; mỗi danh mục thu hẹp `status` về bộ trạng thái của nó. */
export interface ListFilter {
  q?: string;
  status?: string;
}

/** Phần của kho `withPagedList` mà trang danh sách cần. */
export interface MasterListStore<T> {
  readonly items: Signal<readonly T[]>;
  readonly totalItems: Signal<number>;
  readonly page: Signal<number>;
  readonly size: Signal<number>;
  readonly sort: Signal<string | null>;
  readonly filter: Signal<ListFilter>;
  readonly loading: Signal<boolean>;
  readonly error: Signal<ApiError | null>;
  reload(): void;
  setPage(page: number, size: number): void;
  setSort(sort: string): void;
  setFilter(filter: ListFilter): void;
}

/** Đổi một phần bộ lọc; `undefined` là bỏ điều kiện đó. */
export function changeFilter<F extends ListFilter>(filter: F, change: { [K in keyof F]?: F[K] | undefined }): F {
  const next: object = Object.fromEntries(
    Object.entries({ ...filter, ...change }).filter(([, value]) => value !== undefined),
  );
  return next as F;
}

/**
 * Trang danh sách của một danh mục: tìm, lọc trạng thái, nút thêm, bấm dòng để mở. Bộ lọc riêng của danh mục đặt
 * vào trong thẻ này.
 */
@Component({
  selector: 'mep-master-list',
  imports: [FormsModule, RouterLink, MepDataTable, MepFilterBar, MepPageHeader, MepSelect],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header [title]="title()">
      <ng-container actions>
        @if (canImport()) {
          <a class="mep-button mep-button-secondary" [routerLink]="'/imports/new/' + importKind()">Nhập từ tệp</a>
        }
        @if (canCreate()) {
          <a class="mep-button" [routerLink]="path() + '/new'">{{ addLabel() }}</a>
        }
      </ng-container>
    </mep-page-header>
    @if (searchHint(); as hint) {
      <mep-filter-bar
        [placeholder]="hint"
        [search]="store().filter().q ?? null"
        [active]="filtered()"
        (searchChange)="change({ q: $event ?? undefined })"
        (cleared)="clear()"
      >
        <ng-content />
        <mep-select
          ariaLabel="Trạng thái"
          emptyLabel="Mọi trạng thái"
          [options]="statuses()"
          [ngModel]="store().filter().status ?? null"
          (ngModelChange)="setStatus($event)"
        />
      </mep-filter-bar>
    }
    <mep-data-table
      [label]="title()"
      [emptyText]="emptyText()"
      [columns]="columns()"
      [rows]="store().items()"
      [totalItems]="store().totalItems()"
      [page]="store().page()"
      [size]="store().size()"
      [sort]="store().sort()"
      [loading]="store().loading()"
      [rowLink]="linkOf"
      [filtered]="filtered()"
      [error]="store().error()?.detail ?? null"
      (pageChange)="store().setPage($event.page, $event.size)"
      (sortChange)="store().setSort($event)"
      (retry)="store().reload()"
      (clearFilter)="clear()"
    />
  `,
})
export class MasterList<T extends { id: string }> {
  readonly title = input.required<string>();
  /** Đường dẫn của danh sách; trang thêm mới là `<path>/new`, trang chi tiết là `<path>/<id>`. */
  readonly path = input.required<string>();
  readonly addLabel = input.required<string>();
  readonly createPermission = input.required<string>();
  readonly store = input.required<MasterListStore<T>>();
  readonly columns = input.required<readonly MepColumn<T>[]>();
  readonly emptyText = input.required<string>();
  /** Chữ gợi ý ở ô tìm; không có thì danh mục này không tìm, không lọc được. */
  readonly searchHint = input<string>();

  /** Loại tệp nhập của danh mục này, nếu nhập được từ tệp. */
  readonly importKind = input<string>();

  /** Các trạng thái lọc được. */
  readonly statuses = input<readonly MepOption[]>(MASTER_STATUS_OPTIONS);

  private readonly session = inject(SessionStore);

  protected readonly canCreate = computed(() => this.session.can(this.createPermission()));
  protected readonly canImport = computed(
    () => this.importKind() !== undefined && this.canCreate() && this.session.can('platform.import-batch:create'),
  );
  protected readonly filtered = computed(() => Object.keys(this.store().filter()).length > 0);
  protected readonly linkOf = (row: T): string => `${this.path()}/${row.id}`;

  protected setStatus(value: string | null): void {
    this.change({ status: value ?? undefined });
  }

  protected change(change: { q?: string | undefined; status?: string | undefined }): void {
    this.store().setFilter(changeFilter(this.store().filter(), change));
  }

  protected clear(): void {
    this.store().setFilter({});
  }
}
