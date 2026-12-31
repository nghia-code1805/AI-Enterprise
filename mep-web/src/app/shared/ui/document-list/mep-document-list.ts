import { ChangeDetectionStrategy, Component, computed, input, Signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { lastYear, recentRange } from '@shared/dates';
import { DOCUMENT_STATUSES, DocumentStatus, documentStatusLabel, isDocumentStatus } from '@shared/document';
import { MepFilterBar } from '../filter/mep-filter-bar';
import { MepDateInput } from '../input/mep-date-input';
import { MepSelect } from '../input/mep-select';
import { MepColumn, MepDataTable } from '../table/mep-data-table';

/** Phần bộ lọc mà mọi danh sách chứng từ đều có. Khoảng ngày luôn có vì lõi bắt buộc. */
export interface MepDocumentListFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
}

/** Phần của kho `withPagedList` mà khung danh sách dùng. */
export interface MepDocumentListStore<T, F extends MepDocumentListFilter> {
  items: Signal<readonly T[]>;
  totalItems: Signal<number>;
  page: Signal<number>;
  size: Signal<number>;
  sort: Signal<string | null>;
  loading: Signal<boolean>;
  error: Signal<{ detail: string } | null>;
  filter: Signal<F>;
  reload(): void;
  setPage(page: number, size?: number): void;
  setSort(sort: string | null): void;
  setFilter(filter: F): void;
}

/**
 * Khung danh sách của một loại chứng từ: ô tìm, trạng thái, khoảng ngày, bảng, và lời mời tìm rộng ra 12 tháng khi không thấy gì. Bộ lọc
 * riêng của từng loại đặt bên trong, gọi `set` của khung:
 *
 * ```html
 * <mep-document-list #list label="Đơn bán" [store]="store" [columns]="columns" [rowLink]="linkOf" …>
 *   <mep-lookup [ngModel]="store.filter().customerId ?? null" (ngModelChange)="list.set('customerId', $event)" />
 * </mep-document-list>
 * ```
 */
@Component({
  selector: 'mep-document-list',
  imports: [FormsModule, MepDataTable, MepDateInput, MepFilterBar, MepSelect],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-filter-bar
      [placeholder]="placeholder()"
      [search]="store().filter().q ?? null"
      [active]="filtered()"
      (searchChange)="set('q', $event)"
      (cleared)="clear()"
    >
      @if (withStatus()) {
        <mep-select
          ariaLabel="Trạng thái"
          emptyLabel="Mọi trạng thái"
          [options]="statuses"
          [ngModel]="store().filter().status ?? null"
          (ngModelChange)="set('status', $event)"
        />
      }
      <ng-content />
      <span class="mep-document-range">
        {{ dateLabel() }} từ
        <mep-date-input
          ariaLabel="Từ ngày"
          [ngModel]="store().filter().from"
          (ngModelChange)="setRange('from', $event)"
        />
        đến
        <mep-date-input ariaLabel="Đến ngày" [ngModel]="store().filter().to" (ngModelChange)="setRange('to', $event)" />
      </span>
    </mep-filter-bar>
    <mep-data-table
      [label]="label()"
      [emptyText]="emptyText()"
      [columns]="columns()"
      [rows]="store().items()"
      [totalItems]="store().totalItems()"
      [page]="store().page()"
      [size]="store().size()"
      [sort]="store().sort()"
      [loading]="store().loading()"
      [rowLink]="rowLink()"
      [filtered]="filtered()"
      [error]="store().error()?.detail ?? null"
      (pageChange)="store().setPage($event.page, $event.size)"
      (sortChange)="store().setSort($event)"
      (retry)="store().reload()"
      (clearFilter)="clear()"
    />
    @if (canWiden()) {
      <p>
        <button type="button" class="mep-link-button" (click)="widen()">Tìm trong 12 tháng gần đây</button>
      </p>
    }
  `,
  styles: `
    .mep-document-range {
      display: inline-flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.5rem;
    }
    .mep-document-range mep-date-input {
      width: 9rem;
    }
  `,
})
export class MepDocumentList<T extends object, F extends MepDocumentListFilter> {
  readonly store = input.required<MepDocumentListStore<T, F>>();
  readonly columns = input.required<readonly MepColumn<T>[]>();
  readonly rowLink = input.required<(row: T) => string | null>();
  readonly label = input.required<string>();
  readonly emptyText = input.required<string>();
  readonly placeholder = input('Tìm số, diễn giải');
  /** Tắt cho danh sách không có vòng duyệt (bút toán của sổ cái). */
  readonly withStatus = input(true);
  /** Tên của ngày đang lọc: "Ngày đơn". */
  readonly dateLabel = input('Ngày');

  protected readonly statuses = DOCUMENT_STATUSES.map((value) => ({ value, label: documentStatusLabel(value) }));
  protected readonly filtered = computed(() => {
    const { from, to, ...others } = this.store().filter();
    const usual = recentRange();
    return Object.keys(others).length > 0 || from !== usual.from || to !== usual.to;
  });
  /** Không thấy gì mà khoảng ngày còn hẹp hơn một năm: mời tìm rộng ra, giữ các điều kiện khác. */
  protected readonly canWiden = computed(() => {
    const store = this.store();
    return (
      !store.loading() && store.error() === null && store.totalItems() === 0 && store.filter().from > lastYear().from
    );
  });

  /** Đổi một điều kiện; `null` là bỏ điều kiện đó. */
  set(key: 'q' | 'status' | Exclude<keyof F, 'from' | 'to'>, value: string | null): void {
    const { [key]: before, ...others } = this.store().filter();
    if (value === (before ?? null)) {
      return;
    }
    const drop = value === null || (key === 'status' && !isDocumentStatus(value));
    this.store().setFilter((drop ? others : { ...others, [key]: value }) as unknown as F);
  }

  /** Ngày đang gõ dở là `null`: chờ gõ xong. */
  protected setRange(key: 'from' | 'to', value: string | null): void {
    const filter = this.store().filter();
    if (value !== null && value !== filter[key]) {
      this.store().setFilter({ ...filter, [key]: value });
    }
  }

  protected widen(): void {
    this.store().setFilter({ ...this.store().filter(), ...lastYear() });
  }

  protected clear(): void {
    this.store().setFilter(recentRange() as F);
  }
}
