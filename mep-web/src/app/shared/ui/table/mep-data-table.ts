import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  input,
  output,
  untracked,
  viewChild,
} from '@angular/core';
import { formatQuantity, formatViDate, formatVnd } from '@shared/format';
import { Table, TableModule } from 'primeng/table';
import type { TableLazyLoadEvent } from 'primeng/types/table';
import { MepDocumentStatus } from '../document-status/mep-document-status';
import { INVALID_PLACEHOLDER, renderFormatted } from '../internal/render-formatted';

/** Kiểu hiển thị của một cột: chọn bộ định dạng và căn lề. */
export type MepColumnType = 'text' | 'money' | 'quantity' | 'date' | 'status';

/**
 * Một cột của `mep-data-table`. `field` là tên thuộc tính của dòng (cho phép lồng bằng dấu chấm: `customer.name`) và
 * cũng là tên gửi cho lõi khi sắp xếp (`sort=<field>,asc|desc`), nên cột `sortable` phải khớp thuộc tính mà `@SortableBy`
 * của lõi cho phép.
 */
export interface MepColumn<T> {
  field: Extract<keyof T, string> | (string & Record<never, never>);
  /** Tiêu đề cột. */
  header: string;
  /** Mặc định `text`. `money`, `quantity`, `date` đọc chuỗi decimal/ISO của API; `status` là `DocumentStatus`. */
  type?: MepColumnType;
  /** Cho phép bấm tiêu đề để sắp xếp (phía lõi). */
  sortable?: boolean;
  /** Chỉ cho `type: 'date'`: `date` (mặc định) hoặc `datetime`. */
  dateMode?: 'date' | 'datetime';
}

/** Trang (từ 0) và số dòng mỗi trang mà người dùng vừa chọn. */
export interface MepPageChange {
  page: number;
  size: number;
}

/** Thứ tự theo quy ước của lõi: `<thuộc tính>,asc` hoặc `<thuộc tính>,desc`. */
export type MepSortChange = `${string},asc` | `${string},desc`;

/** Các cỡ trang cho chọn; lõi từ chối `size` > 200 (`PageQuery.MAX_SIZE`) nên không có lựa chọn lớn hơn. */
const PAGE_SIZE_OPTIONS: number[] = [20, 50, 100, 200];

interface CellView {
  /** `empty`: chưa có giá trị; `status`: nhãn trạng thái chứng từ; `text`: chữ (kể cả ô sai định dạng). */
  kind: 'empty' | 'status' | 'text';
  text: string;
  /** Giá trị gốc cho cột `status` (thành phần nhãn tự xử lý giá trị lạ). */
  raw: unknown;
  numeric: boolean;
  negative: boolean;
  invalid: boolean;
}

interface ViewRow {
  key: string;
  cells: CellView[];
}

interface ColumnView {
  field: string;
  header: string;
  type: MepColumnType;
  sortable: boolean;
  numeric: boolean;
  dateMode: 'date' | 'datetime';
}

/** Đọc thuộc tính (có thể lồng) của chính đối tượng, không đi qua prototype (`__proto__`, `constructor`…). */
function resolveField(row: unknown, path: string): unknown {
  let current: unknown = row;
  for (const key of path.split('.')) {
    if (typeof current !== 'object' || current === null || !Object.prototype.hasOwnProperty.call(current, key)) {
      return undefined;
    }
    current = (current as Record<string, unknown>)[key];
  }
  return current;
}

const isEmpty = (value: unknown): boolean => value === null || value === undefined || value === '';

function cellOf(column: ColumnView, value: unknown): CellView {
  const base = { raw: value, numeric: column.numeric, negative: false, invalid: false };
  if (isEmpty(value)) {
    return { ...base, kind: 'empty', text: INVALID_PLACEHOLDER };
  }
  if (column.type === 'status') {
    return { ...base, kind: 'status', text: '' };
  }
  const invalid: CellView = { ...base, kind: 'text', text: INVALID_PLACEHOLDER, invalid: true };
  if (column.type === 'text') {
    return typeof value === 'string' || typeof value === 'number' || typeof value === 'boolean'
      ? { ...base, kind: 'text', text: String(value) }
      : invalid;
  }
  // Tiền, số lượng, ngày luôn là chuỗi của API: số JS lọt vào đã mất chính xác nên không hiện như thật.
  if (typeof value !== 'string') {
    return invalid;
  }
  const format =
    column.type === 'money'
      ? formatVnd
      : column.type === 'quantity'
        ? formatQuantity
        : (text: string) => formatViDate(text, column.dateMode);
  const rendered = renderFormatted(value, format);
  return { ...base, kind: 'text', text: rendered.text, negative: rendered.negative, invalid: rendered.invalid };
}

/** `'code,desc'` → trường và hướng PrimeNG (1 tăng, -1 giảm); `'code'` là tăng; sai dạng là `null`. */
function parseSort(sort: string | null): { field: string; order: 1 | -1 } | null {
  if (sort === null || sort === '') {
    return null;
  }
  const comma = sort.lastIndexOf(',');
  if (comma === -1) {
    return { field: sort, order: 1 };
  }
  const direction = sort.slice(comma + 1);
  if (direction !== 'asc' && direction !== 'desc') {
    return null;
  }
  return { field: sort.slice(0, comma), order: direction === 'asc' ? 1 : -1 };
}

/**
 * Bảng danh sách phân trang và sắp xếp **phía máy chủ**: `<mep-data-table [columns] [rows] [totalItems] [page] [size]
 * [sort] [loading] (pageChange) (sortChange) />`. Bọc `p-table` ở chế độ `lazy`; không tự sắp xếp hay cắt trang. Khớp
 * `withPagedList`: `page`, `size`, `sort` lấy từ kho, `pageChange` gọi `setPage(page, size)`, `sortChange` gọi
 * `setSort(sort)`.
 *
 * **Sự kiện chỉ phát khi khác đầu vào.** PrimeNG phát `onLazyLoad` ở nhiều lúc (đổi trang, đổi thứ tự, đặt lại
 * `sortField` từ đầu vào) và mỗi lần mang cả trang lẫn thứ tự. Thành phần so với `page`/`size`/`sort` hiện có: sự
 * kiện trùng đầu vào không phát gì, nên không có vòng lặp "kho đổi → bảng phát → kho tải lại". PrimeNG không tự phát
 * sự kiện lúc khởi tạo (`lazyLoadOnInit` tắt): màn hình tự gọi tải trang đầu. Khi thứ tự đổi chỉ phát `sortChange` (đổi
 * thứ tự luôn về trang đầu, kho làm việc đó trong `setSort`); khi trang hoặc cỡ trang đổi mới phát `pageChange`.
 *
 * **Bỏ sắp xếp** (`sortOrder` 0 hoặc `null`, không có trường) không phát gì: giao diện không bật `removableSort` nên
 * người dùng không tạo được trạng thái này, và `MepSortChange` không có giá trị "không sắp xếp". Cột không `sortable`
 * hoặc trường lạ cũng không bao giờ thành `sortChange`.
 *
 * Ô tiền, số lượng, ngày dùng cùng bộ định dạng với `mep-money`, `mep-quantity`, `mep-date`: giá trị rỗng hiện `—`, chuỗi
 * sai hiện `—` (`mep-invalid`) và chỉ ảnh hưởng đúng ô đó. Mọi văn bản hiện bằng nội suy (HTML không được diễn giải).
 */
@Component({
  selector: 'mep-data-table',
  imports: [TableModule, MepDocumentStatus],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="mep-table" [attr.aria-label]="label() ?? null" [attr.aria-busy]="loading()">
      <p-table
        [value]="viewRows()"
        dataKey="key"
        [rowTrackBy]="trackByKey"
        [lazy]="true"
        [lazyLoadOnInit]="false"
        [resetPageOnSort]="false"
        [paginator]="totalItems() > 0"
        [rows]="size()"
        [first]="first()"
        [totalRecords]="totalItems()"
        [rowsPerPageOptions]="pageSizeOptions"
        [showCurrentPageReport]="true"
        currentPageReportTemplate="Hiển thị {first}–{last} / {totalRecords} dòng"
        [sortField]="sortState()?.field ?? null"
        [sortOrder]="sortState()?.order ?? 1"
        [loading]="loading()"
        (onLazyLoad)="onLazyLoad($event)"
      >
        <ng-template #header>
          <tr>
            @for (column of columnViews(); track column.field) {
              @if (column.sortable) {
                <th [pSortableColumn]="column.field" [class.mep-cell-numeric]="column.numeric">
                  {{ column.header }}
                  <p-sort-icon [field]="column.field" />
                </th>
              } @else {
                <th [class.mep-cell-numeric]="column.numeric">{{ column.header }}</th>
              }
            }
          </tr>
        </ng-template>
        <ng-template #body let-item>
          <tr>
            @for (cell of item.cells; track $index) {
              <td [class.mep-cell-numeric]="cell.numeric">
                @switch (cell.kind) {
                  @case ('empty') {
                    <span class="mep-empty" title="Chưa có giá trị">{{ cell.text }}</span>
                  }
                  @case ('status') {
                    <mep-document-status [status]="cell.raw" />
                  }
                  @default {
                    <span
                      class="mep-value"
                      [class.mep-negative]="cell.negative"
                      [class.mep-invalid]="cell.invalid"
                      [attr.title]="cell.invalid ? 'Giá trị không hợp lệ' : null"
                      >{{ cell.text }}</span
                    >
                  }
                }
              </td>
            }
          </tr>
        </ng-template>
        <ng-template #emptymessage>
          <tr>
            <td [attr.colspan]="columnViews().length">Không có dữ liệu</td>
          </tr>
        </ng-template>
      </p-table>
    </section>
  `,
  styles: `
    :host {
      display: block;
    }
    .mep-cell-numeric {
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .mep-negative {
      color: var(--p-red-600, #dc2626);
    }
    .mep-invalid,
    .mep-empty {
      color: var(--p-text-muted-color, #64748b);
    }
  `,
})
export class MepDataTable<T extends object> {
  readonly columns = input.required<readonly MepColumn<T>[]>();
  readonly rows = input<readonly T[]>([]);
  /** Tổng số dòng thỏa điều kiện trên mọi trang (`PageResult.totalItems`). */
  readonly totalItems = input(0);
  /** Trang hiện tại, từ 0. */
  readonly page = input(0);
  /** Số dòng mỗi trang. */
  readonly size = input(20);
  /** Thứ tự hiện tại `'<thuộc tính>,asc|desc'` hoặc `null`. */
  readonly sort = input<string | null>(null);
  readonly loading = input(false);
  /** Nhãn cho trình đọc màn hình (tên của danh sách). */
  readonly label = input<string>();

  readonly pageChange = output<MepPageChange>();
  readonly sortChange = output<MepSortChange>();

  protected readonly pageSizeOptions = PAGE_SIZE_OPTIONS;
  protected readonly first = computed(() => this.page() * this.size());
  protected readonly sortState = computed(() => parseSort(this.sort()));
  /** Thứ tự hiện tại ở dạng chuẩn `<thuộc tính>,asc|desc` (`'code'` trần là `'code,asc'`). */
  private readonly normalizedSort = computed<MepSortChange | null>(() => {
    const state = this.sortState();
    return state === null ? null : `${state.field},${state.order === 1 ? 'asc' : 'desc'}`;
  });

  protected readonly columnViews = computed<ColumnView[]>(() =>
    this.columns().map((column) => {
      const type = column.type ?? 'text';
      return {
        field: column.field,
        header: column.header,
        type,
        sortable: column.sortable === true,
        numeric: type === 'money' || type === 'quantity',
        dateMode: column.dateMode ?? 'date',
      };
    }),
  );

  protected readonly viewRows = computed<ViewRow[]>(() => {
    const columns = this.columnViews();
    return this.rows().map((row, index) => {
      const id = resolveField(row, 'id');
      return {
        key: typeof id === 'string' || typeof id === 'number' ? String(id) : `#${String(index)}`,
        cells: columns.map((column) => cellOf(column, resolveField(row, column.field))),
      };
    });
  });

  /** Tên các cột có ô sai định dạng (chỉ tên cột do mã đặt, không chép giá trị) để ghi log một dòng mỗi lần đổi. */
  private readonly invalidColumns = computed(() => {
    const columns = this.columnViews();
    const bad = new Set<string>();
    for (const row of this.viewRows()) {
      row.cells.forEach((cell, index) => {
        if (cell.invalid) {
          bad.add(columns[index]?.field ?? '?');
        }
      });
    }
    return Array.from(bad).join(', ');
  });

  private readonly table = viewChild(Table);

  protected readonly trackByKey = (_index: number, item: ViewRow): string => item.key;

  constructor() {
    // PrimeNG chỉ báo cho tiêu đề cột (aria-sort, biểu tượng) khi thứ tự đổi sang một trường; khi về `null` nó bỏ qua nên
    // tiêu đề còn dấu cũ. Đồng bộ thẳng trạng thái sắp xếp của bảng rồi báo cho các tiêu đề.
    effect(() => {
      const table = this.table();
      const state = this.sortState();
      if (table) {
        untracked(() => {
          table.sortField = state?.field ?? null;
          table.sortOrder = state?.order ?? 1;
          table.tableService.onSort(state);
        });
      }
    });
    effect(() => {
      const fields = this.invalidColumns();
      if (fields !== '') {
        console.error(`mep-data-table: ô sai định dạng ở cột ${fields}, hiện "—" thay thế.`);
      }
    });
  }

  protected onLazyLoad(event: TableLazyLoadEvent): void {
    const requested = this.requestedSort(event);
    if (requested !== null && requested !== this.normalizedSort()) {
      this.sortChange.emit(requested);
      return;
    }
    const { first, rows } = event;
    const offset = first ?? 0;
    if (
      rows === undefined ||
      rows === null ||
      !Number.isInteger(rows) ||
      rows < 1 ||
      !Number.isInteger(offset) ||
      offset < 0
    ) {
      return;
    }
    const page = Math.floor(offset / rows);
    if (page !== this.page() || rows !== this.size()) {
      this.pageChange.emit({ page, size: rows });
    }
  }

  /** Thứ tự mà sự kiện yêu cầu, nếu hợp lệ và thuộc một cột `sortable`; ngược lại `null`. */
  private requestedSort(event: TableLazyLoadEvent): MepSortChange | null {
    const { sortField, sortOrder } = event;
    if (typeof sortField !== 'string' || (sortOrder !== 1 && sortOrder !== -1)) {
      return null;
    }
    if (!this.columnViews().some((column) => column.sortable && column.field === sortField)) {
      return null;
    }
    return `${sortField},${sortOrder === 1 ? 'asc' : 'desc'}`;
  }
}
