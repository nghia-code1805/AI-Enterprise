import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { FormsModule } from '@angular/forms';
import type { UrlTree } from '@angular/router';
import type { AllRows } from '@core/state';
import { flattenTree, pathTo, TreeItem } from '@shared/tree';
import { MepFilterBar, MepSelect, MepTreeRow, MepTreeTable } from '@ui';
import { changeFilter } from './master-list';
import { isMasterStatus, MASTER_STATUS, MASTER_STATUS_OPTIONS, MasterFilter } from './master-status';
import type { MasterView } from './record-page';

export type MasterTreeItem = MasterView & TreeItem;

/** Phần riêng của mỗi loại cây: các cột sau tên, liên kết mở, liên kết thêm cấp dưới. */
export interface MasterTreeView {
  cells: readonly string[];
  link: string;
  addLink: UrlTree | null;
}

/**
 * Danh mục dạng cây. Không lọc gì thì là bảng thụt dòng; đang tìm hay lọc thì là danh sách phẳng kèm đường dẫn từ gốc, vì cây bị lọc dở
 * khó đọc.
 */
@Component({
  selector: 'mep-master-tree',
  imports: [FormsModule, MepFilterBar, MepSelect, MepTreeTable],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-filter-bar
      placeholder="Tìm mã, tên"
      [search]="filter().q ?? null"
      [active]="filtered()"
      (searchChange)="change({ q: $event ?? undefined })"
      (cleared)="filterChange.emit({})"
    >
      <mep-select
        ariaLabel="Trạng thái"
        emptyLabel="Mọi trạng thái"
        [options]="statuses"
        [ngModel]="filter().status ?? null"
        (ngModelChange)="setStatus($event)"
      />
    </mep-filter-bar>
    @if (cut(); as shown) {
      <p class="mep-note">Chỉ hiện {{ shown }} dòng đầu. Tìm theo mã hoặc tên để thấy các dòng còn lại.</p>
    }
    <mep-tree-table
      [label]="label()"
      [headers]="allHeaders()"
      [rows]="rows()"
      [loading]="source().loading()"
      [error]="source().error()?.detail ?? null"
      [emptyText]="filtered() ? 'Không có kết quả với bộ lọc này.' : emptyText()"
      (retry)="source().load()"
    />
  `,
})
export class MasterTree<T extends MasterTreeItem> {
  readonly label = input.required<string>();
  /** Tiêu đề các cột sau cột tên. */
  readonly headers = input.required<readonly string[]>();
  readonly emptyText = input.required<string>();
  /** Cả cây: để vẽ, và để viết đường dẫn. */
  readonly all = input.required<AllRows<T>>();
  /** Kết quả của bộ lọc hiện tại; chỉ dùng khi đang lọc. */
  readonly found = input.required<AllRows<T>>();
  readonly filter = input.required<MasterFilter>();
  readonly compare = input.required<(a: T, b: T) => number>();
  readonly describe = input.required<(item: T) => MasterTreeView>();

  readonly filterChange = output<MasterFilter>();

  protected readonly statuses = MASTER_STATUS_OPTIONS;
  protected readonly filtered = computed(() => Object.keys(this.filter()).length > 0);
  protected readonly source = computed(() => (this.filtered() ? this.found() : this.all()));
  protected readonly allHeaders = computed(() => ['Tên', ...this.headers()]);
  protected readonly cut = computed(() => {
    const { items, total } = this.source();
    return total() > items().length ? items().length : null;
  });

  protected readonly rows = computed<MepTreeRow[]>(() => {
    if (!this.filtered()) {
      return flattenTree(this.all().items(), this.compare()).map(({ item, depth }) => this.rowOf(item, depth));
    }
    const byId = new Map(
      this.all()
        .items()
        .map((item) => [item.id, item]),
    );
    return this.found()
      .items()
      .map((item) => ({
        ...this.rowOf(item, 0),
        path: pathTo(byId, item.id)
          .map(({ code }) => code)
          .join(' › '),
      }));
  });

  protected setStatus(value: string | null): void {
    this.change({ status: isMasterStatus(value) ? value : undefined });
  }

  protected change(change: { q?: string | undefined; status?: MasterFilter['status'] | undefined }): void {
    this.filterChange.emit(changeFilter(this.filter(), change));
  }

  private rowOf(item: T, depth: number): MepTreeRow {
    const { cells, link, addLink } = this.describe()(item);
    return {
      id: item.id,
      depth,
      code: item.code,
      link,
      cells: [item.name, ...cells],
      tag: MASTER_STATUS[item.status],
      ...(addLink === null ? {} : { addLink }),
    };
  }
}
