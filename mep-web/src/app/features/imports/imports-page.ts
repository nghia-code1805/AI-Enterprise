import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { ImportBatchView } from '@api/generated';
import { SessionStore } from '@core/session';
import { MepColumn, MepDataTable, MepOption, MepPageHeader, MepSelect } from '@ui';
import { IMPORT_GROUPS, importKindInfo } from './import-kinds';
import { BATCH_STATUS, BatchFilter, ImportBatchListStore, ImportKinds, isBatchStatus } from './import.store';

type BatchRow = ImportBatchView & { kindLabel: string };

/** Nhập từ tệp: chọn loại dữ liệu để nhập, và các lần nhập đã qua. */
@Component({
  selector: 'mep-imports-page',
  imports: [FormsModule, RouterLink, MepDataTable, MepPageHeader, MepSelect],
  providers: [ImportBatchListStore, ImportKinds],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Nhập từ tệp">
      <p>Thêm nhiều dòng một lần từ tệp Excel hoặc CSV. Tệp chỉ thêm mới, không sửa dữ liệu đã có.</p>
    </mep-page-header>
    @if (kinds.error(); as text) {
      <p role="alert">
        Không tải được danh sách loại tệp. {{ text }}
        <button type="button" class="mep-link-button" (click)="kinds.load()">Thử lại</button>
      </p>
    }
    @if (canUpload && kinds.list() !== null) {
      <h2>Chọn loại dữ liệu</h2>
      @if (groups().length === 0) {
        <p>Bạn chưa có quyền tạo loại dữ liệu nào nhập được từ tệp.</p>
      } @else {
        <div class="mep-import-groups" data-testid="import-kinds">
          @for (group of groups(); track group.name) {
            <section>
              <h3>{{ group.name }}</h3>
              <ul>
                @for (kind of group.kinds; track kind.kind) {
                  <li>
                    <a [routerLink]="['/imports/new', kind.kind]">{{ kind.displayName }}</a>
                  </li>
                }
              </ul>
            </section>
          }
        </div>
      }
    }
    <h2>Các lần nhập</h2>
    <div class="mep-import-filter">
      <mep-select
        ariaLabel="Loại dữ liệu"
        emptyLabel="Mọi loại dữ liệu"
        [options]="kindOptions()"
        [ngModel]="store.filter().kind ?? null"
        (ngModelChange)="change({ kind: $event })"
      />
      <mep-select
        ariaLabel="Trạng thái"
        emptyLabel="Mọi trạng thái"
        [options]="statuses"
        [ngModel]="store.filter().status ?? null"
        (ngModelChange)="change({ status: $event })"
      />
    </div>
    <mep-data-table
      label="Các lần nhập"
      emptyText="Chưa có lần nhập nào."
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
  styles: `
    .mep-import-groups {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(17rem, 1fr));
      gap: 0.5rem 1.5rem;
    }
    h3 {
      margin: 0.5rem 0 0.25rem;
      font-size: 1rem;
    }
    ul {
      margin: 0;
      padding: 0;
      list-style: none;
    }
    li {
      padding: 0.25rem 0;
    }
    a {
      color: var(--p-primary-color, #1d4ed8);
    }
    .mep-import-filter {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem 0.75rem;
      margin-bottom: 0.75rem;
    }
  `,
})
export class ImportsPage {
  protected readonly store = inject(ImportBatchListStore);
  protected readonly kinds = inject(ImportKinds);
  protected readonly canUpload = inject(SessionStore).can('platform.import-batch:create');

  protected readonly groups = computed(() => {
    const kinds = this.kinds.list() ?? [];
    return IMPORT_GROUPS.map((name) => ({
      name,
      kinds: kinds.filter(({ kind }) => importKindInfo(kind).group === name),
    })).filter((group) => group.kinds.length > 0);
  });
  protected readonly kindOptions = computed<readonly MepOption[]>(() =>
    (this.kinds.list() ?? []).map(({ kind, displayName }) => ({ value: kind, label: displayName })),
  );
  protected readonly statuses: readonly MepOption[] = Object.entries(BATCH_STATUS).map(([value, { label }]) => ({
    value,
    label,
  }));
  protected readonly filtered = computed(() => Object.keys(this.store.filter()).length > 0);
  protected readonly rows = computed<BatchRow[]>(() =>
    this.store.items().map((batch) => ({ ...batch, kindLabel: this.kinds.label(batch.kind) })),
  );
  protected readonly columns: readonly MepColumn<BatchRow>[] = [
    { field: 'fileName', header: 'Tệp' },
    { field: 'kindLabel', header: 'Loại dữ liệu' },
    { field: 'createdBy', header: 'Người tải', type: 'ref', refKind: 'USER' },
    { field: 'createdAt', header: 'Tải lúc', type: 'date', dateMode: 'datetime', sortable: true },
    { field: 'totalRows', header: 'Số dòng' },
    { field: 'errorRows', header: 'Dòng lỗi' },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: BATCH_STATUS, sortable: true },
  ];
  protected readonly linkOf = (row: BatchRow): string => `/imports/${row.id}`;

  constructor() {
    this.store.load();
  }

  protected change(change: { kind?: string | null; status?: string | null }): void {
    const { kind = null, status = null } = { ...this.store.filter(), ...change };
    const next: BatchFilter = {
      ...(kind === null ? {} : { kind }),
      ...(isBatchStatus(status) ? { status } : {}),
    };
    this.store.setFilter(next);
  }
}
