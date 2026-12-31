import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  output,
  untracked,
  viewChild,
} from '@angular/core';
import { Location } from '@angular/common';
import { Router, RouterLink, UrlTree } from '@angular/router';
import { formatQuantity, formatUnitPrice, formatViDate, formatVnd } from '@shared/format';
import type { LabelKind } from '@shared/labels';
import { Table, TableModule } from 'primeng/table';
import type { TableLazyLoadEvent } from 'primeng/types/table';
import { MepDocumentStatus } from '../document-status/mep-document-status';
import { INVALID_PLACEHOLDER, renderFormatted } from '../internal/render-formatted';
import { MepRef } from '../ref/mep-ref';
import { MepTag, MepTagView } from '../tag/mep-tag';

/** Kiểu hiển thị của một cột: chọn bộ định dạng và căn lề. */
export type MepColumnType = 'text' | 'money' | 'quantity' | 'unitPrice' | 'date' | 'status' | 'tag' | 'ref';

/**
 * Một cột của `mep-data-table`. `field` là tên thuộc tính của dòng (cho phép lồng bằng dấu chấm: `customer.name`) và
 * cũng là tên gửi cho lõi khi sắp xếp (`sort=<field>,asc|desc`), nên cột `sortable` phải khớp thuộc tính mà `@SortableBy`
 * của lõi cho phép.
 */
export interface MepColumn<T> {
  field: Extract<keyof T, string> | (string & Record<never, never>);
  /** Tiêu đề cột. */
  header: string;
  /**
   * Mặc định `text`. `money`, `quantity`, `unitPrice`, `date` đọc chuỗi decimal/ISO của API; `status` là `DocumentStatus`; `tag` là trạng
   * thái khác, chữ và màu tra ở `tags`; `ref` là id, tên tra ở `/api/labels` theo `refKind`.
   */
  type?: MepColumnType;
  /** Cho phép bấm tiêu đề để sắp xếp (phía lõi). */
  sortable?: boolean;
  /** Chỉ cho `type: 'date'`: `date` (mặc định) hoặc `datetime`. */
  dateMode?: 'date' | 'datetime';
  /** Chỉ cho `type: 'tag'`: chữ và sắc thái theo giá trị; giá trị không có ở đây hiện "Không rõ". */
  tags?: Readonly<Record<string, MepTagView>>;
  /** Chỉ cho `type: 'ref'`: một loại, hoặc theo từng dòng (đối tác là khách hàng hay nhà cung cấp); `null` thì ô trống. */
  refKind?: LabelKind | ((row: T) => LabelKind | null);
  /** Chữ thay cho dấu gạch khi chưa có giá trị. Cần cho cột đầu của danh sách mở được chi tiết: chữ này là liên kết. */
  emptyText?: string;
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
  kind: 'empty' | 'status' | 'tag' | 'ref' | 'text';
  text: string;
  /** Giá trị gốc cho cột `status` (thành phần nhãn tự xử lý giá trị lạ). */
  raw: unknown;
  numeric: boolean;
  negative: boolean;
  invalid: boolean;
  tag?: MepTagView;
  ref?: { kind: LabelKind; id: string };
}

interface ViewRow {
  key: string;
  /** Địa chỉ trang chi tiết của dòng, hoặc `null`. */
  link: string | null;
  /** Cùng địa chỉ, đã tách phần tham số (`?partnerId=…`) để dùng cho thẻ liên kết. */
  target: UrlTree | null;
  /** Dòng không còn hiệu lực. */
  struck: boolean;
  cells: CellView[];
}

interface ColumnView {
  field: string;
  header: string;
  type: MepColumnType;
  sortable: boolean;
  numeric: boolean;
  dateMode: 'date' | 'datetime';
  tags: Readonly<Record<string, MepTagView>>;
  refKind: ((row: unknown) => LabelKind | null) | null;
  emptyText: string | null;
}

const UNKNOWN_TAG: MepTagView = { label: 'Không rõ', tone: 'neutral' };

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

function cellOf(column: ColumnView, value: unknown, row: unknown): CellView {
  const base = { raw: value, numeric: column.numeric, negative: false, invalid: false };
  if (isEmpty(value)) {
    return column.emptyText === null
      ? { ...base, kind: 'empty', text: INVALID_PLACEHOLDER }
      : { ...base, kind: 'text', text: column.emptyText };
  }
  if (column.type === 'status') {
    return { ...base, kind: 'status', text: '' };
  }
  if (column.type === 'tag') {
    const known = typeof value === 'string' && Object.hasOwn(column.tags, value) ? column.tags[value] : undefined;
    return { ...base, kind: 'tag', text: '', tag: known ?? UNKNOWN_TAG };
  }
  if (column.type === 'ref' && column.refKind !== null && typeof value === 'string') {
    const kind = column.refKind(row);
    return kind === null
      ? { ...base, kind: 'empty', text: INVALID_PLACEHOLDER }
      : { ...base, kind: 'ref', text: '', ref: { kind, id: value } };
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
        : column.type === 'unitPrice'
          ? formatUnitPrice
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
 * **Mở chi tiết.** Có `rowLink` thì ô đầu của mỗi dòng là một liên kết thật (bàn phím, trình đọc màn hình, menu chuột phải đều dùng
 * được), và bấm vào bất kỳ chỗ nào của dòng cũng mở. Bấm giữa chuột, hoặc giữ `Ctrl` khi bấm, thì mở tab mới. Đang bôi đen chữ để
 * chép thì không mở.
 *
 * **Không có dòng nào** thì nói rõ vì sao: tải lỗi (`error`, có nút thử lại), không có gì khớp bộ lọc (`filtered`, có nút bỏ lọc),
 * hay danh sách còn trống (`emptyText`). Tải lỗi mà còn dòng của lần trước thì các dòng ở lại, lỗi hiện phía trên.
 *
 * Ô tiền, số lượng, ngày dùng cùng bộ định dạng với `mep-money`, `mep-quantity`, `mep-date`: giá trị rỗng hiện `—`, chuỗi
 * sai hiện `—` (`mep-invalid`) và chỉ ảnh hưởng đúng ô đó. Mọi văn bản hiện bằng nội suy (HTML không được diễn giải).
 */
@Component({
  selector: 'mep-data-table',
  imports: [TableModule, RouterLink, MepDocumentStatus, MepRef, MepTag],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '(click)': 'onClick($event)',
    '(auxclick)': 'onAuxClick($event)',
    '(mousedown)': 'onMouseDown($event)',
  },
  template: `
    <section class="mep-table" [attr.aria-label]="label() ?? null" [attr.aria-busy]="loading()">
      @if (error() !== null && rows().length > 0) {
        <p class="mep-note" role="alert">
          Chưa tải lại được, danh sách dưới đây có thể đã cũ. {{ error() }}
          <button type="button" class="mep-link-button" (click)="retry.emit()">Thử lại</button>
        </p>
      }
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
          <tr
            [class.mep-row-link]="item.link !== null"
            [class.mep-row-struck]="item.struck"
            [attr.data-row-link]="item.link"
          >
            @for (cell of item.cells; track $index) {
              <td [class.mep-cell-numeric]="cell.numeric">
                @if ($first && item.link !== null && cell.kind === 'text') {
                  <a class="mep-row-anchor" [routerLink]="item.target">{{ cell.text }}</a>
                } @else if ($first && item.link !== null && cell.kind === 'ref') {
                  <a class="mep-row-anchor" [routerLink]="item.target"
                    ><mep-ref [kind]="cell.ref.kind" [id]="cell.ref.id"
                  /></a>
                } @else {
                  @switch (cell.kind) {
                    @case ('empty') {
                      <span class="mep-empty" title="Chưa có giá trị">{{ cell.text }}</span>
                    }
                    @case ('status') {
                      <mep-document-status [status]="cell.raw" />
                    }
                    @case ('tag') {
                      <mep-tag [label]="cell.tag.label" [tone]="cell.tag.tone" />
                    }
                    @case ('ref') {
                      <mep-ref [kind]="cell.ref.kind" [id]="cell.ref.id" />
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
                }
              </td>
            }
          </tr>
        </ng-template>
        <ng-template #emptymessage>
          <tr>
            <td [attr.colspan]="columnViews().length">
              @if (error(); as text) {
                <span role="alert">Không tải được danh sách. {{ text }}</span>
                <button type="button" class="mep-link-button" (click)="retry.emit()">Thử lại</button>
              } @else if (filtered()) {
                Không có kết quả với bộ lọc này.
                <button type="button" class="mep-link-button" (click)="clearFilter.emit()">Bỏ lọc</button>
              } @else {
                {{ emptyText() }}
              }
            </td>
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
    .mep-row-link {
      cursor: pointer;
    }
    .mep-row-link:hover > td {
      background: var(--p-content-hover-background, #f1f5f9);
    }
    .mep-row-struck .mep-value {
      color: var(--p-text-muted-color, #64748b);
      text-decoration: line-through;
    }
    .mep-row-anchor {
      color: var(--p-primary-color, #1d4ed8);
      text-decoration: none;
    }
    .mep-row-anchor:hover {
      text-decoration: underline;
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
  /** Địa chỉ trang chi tiết của một dòng (`/masterdata/customers/…`); không có thì dòng không bấm được. Cột đầu phải là cột chữ hoặc cột `ref`. */
  readonly rowLink = input<(row: T) => string | null>();
  /** Dòng không còn hiệu lực: chữ mờ và gạch ngang. Luôn kèm một cột nói bằng chữ vì sao. */
  readonly rowStruck = input<(row: T) => boolean>(() => false);
  /** Câu hiện khi danh sách còn trống và không lọc gì. */
  readonly emptyText = input('Không có dữ liệu');
  /** Đang có điều kiện lọc: không có dòng nào thì đó là do bộ lọc. */
  readonly filtered = input(false);
  /** Câu nói vì sao lần tải gần nhất lỗi (`ApiError.detail`), hoặc `null`. */
  readonly error = input<string | null>(null);

  readonly retry = output();
  readonly clearFilter = output();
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
        numeric: type === 'money' || type === 'quantity' || type === 'unitPrice',
        dateMode: column.dateMode ?? 'date',
        tags: column.tags ?? {},
        refKind:
          typeof column.refKind === 'function'
            ? (column.refKind as (row: unknown) => LabelKind | null)
            : column.refKind === undefined
              ? null
              : () => column.refKind as LabelKind,
        emptyText: column.emptyText ?? null,
      };
    }),
  );

  protected readonly viewRows = computed<ViewRow[]>(() => {
    const columns = this.columnViews();
    const linkOf = this.rowLink();
    const struck = this.rowStruck();
    return this.rows().map((row, index) => {
      const id = resolveField(row, 'id');
      const link = linkOf === undefined ? null : linkOf(row);
      return {
        link,
        target: link === null ? null : this.router.parseUrl(link),
        struck: struck(row),
        key: typeof id === 'string' || typeof id === 'number' ? String(id) : `#${String(index)}`,
        cells: columns.map((column) => cellOf(column, resolveField(row, column.field), row)),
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
  private readonly router = inject(Router);
  private readonly location = inject(Location);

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

  protected onClick(event: MouseEvent): void {
    const link = this.linkAt(event);
    if (link === null || (window.getSelection()?.toString() ?? '') !== '') {
      return;
    }
    if (event.ctrlKey || event.metaKey) {
      this.openTab(link);
    } else {
      void this.router.navigateByUrl(link);
    }
  }

  protected onAuxClick(event: MouseEvent): void {
    const link = event.button === 1 ? this.linkAt(event) : null;
    if (link !== null) {
      event.preventDefault();
      this.openTab(link);
    }
  }

  /** Bấm giữa trên Windows mặc định bật chế độ cuộn: chặn trên dòng mở được. */
  protected onMouseDown(event: MouseEvent): void {
    if (event.button === 1 && this.linkAt(event) !== null) {
      event.preventDefault();
    }
  }

  /** Địa chỉ của dòng chứa chỗ vừa bấm; bấm vào liên kết hay nút trong dòng thì để chính nó xử lý. */
  private linkAt(event: MouseEvent): string | null {
    const target = event.target;
    if (!(target instanceof Element) || target.closest('a, button, input, select, label') !== null) {
      return null;
    }
    return target.closest('tr[data-row-link]')?.getAttribute('data-row-link') ?? null;
  }

  private openTab(link: string): void {
    window.open(this.location.prepareExternalUrl(link), '_blank', 'noopener');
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
