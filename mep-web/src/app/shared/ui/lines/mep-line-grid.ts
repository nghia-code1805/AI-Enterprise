import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  ElementRef,
  inject,
  Injector,
  input,
  output,
  signal,
} from '@angular/core';
import { AbstractControl, FormArray, FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { formatFactor, formatQuantity, formatUnitPrice, formatViDate, formatVnd } from '@shared/format';
import type { LabelKind } from '@shared/labels';
import type { Observable } from 'rxjs';
import { MepFieldError } from '../field-error/mep-field-error';
import { MepDateInput } from '../input/mep-date-input';
import { MepDecimalInput, MepDecimalKind } from '../input/mep-decimal-input';
import { MepField } from '../input/mep-field';
import { MepOption, MepSelect } from '../input/mep-select';
import { MepTextInput } from '../input/mep-text-input';
import { renderFormatted } from '../internal/render-formatted';
import { LookupOption, MepLookup } from '../lookup/mep-lookup';
import { MepProgress } from '../progress/mep-progress';
import { MepRef } from '../ref/mep-ref';

interface LineLookup {
  search: (term: string) => Observable<LookupOption[]>;
  resolve?: (id: string) => Observable<LookupOption | null>;
}

interface LineColumnBase {
  /** Tên ô trong `FormGroup` của dòng, trùng tên trường của lõi để lỗi `lines[2].quantity` về đúng ô. */
  field: string;
  header: string;
  /** Bề rộng CSS (`8rem`); không có thì chia phần còn lại. */
  width?: string;
  required?: boolean;
  /** Chỉ những dòng thỏa mới có ô nhập (số lô của mặt hàng theo dõi lô); dòng khác hiện dấu gạch. */
  when?: (line: FormGroup) => boolean;
  /** Câu nhắc hiện ngay dưới ô khi đang nhập; không chặn lưu. Đọc tín hiệu bên trong thì câu tự cập nhật. */
  warning?: (line: FormGroup) => string | null;
}

/** Việc riêng trên một dòng, hiện thành nút cạnh nút xóa: tách dòng để lấy từ hai lô. */
export interface MepRowAction {
  label: string;
  /** Lớp biểu tượng `pi pi-…`. */
  icon: string;
}

/**
 * Một cột của `mep-line-grid`. Ba loại không phải ô nhập: `display` là chữ tính từ giá trị của dòng (thành tiền), `ref` là tên tra theo id
 * (mặt hàng lấy từ chứng từ nguồn, và mọi id khi chỉ xem), `progress` là thanh tiến độ (đã nhận trên số đặt). `check` chỉ dùng khi nhập.
 */
export type MepLineColumn =
  | (LineColumnBase &
      LineLookup & {
        kind: 'lookup';
        /** Nguồn gợi ý khác nhau theo dòng (khách hàng hay nhà cung cấp, tùy tài khoản). Trả về cùng một đối tượng cho cùng một loại. */
        forLine?: (line: FormGroup) => LineLookup;
        /** Để hiện mã và tên khi chỉ xem; không có thì hiện nguyên giá trị (số hiệu tài khoản). */
        refKind?: LabelKind;
      })
  | (LineColumnBase & { kind: 'ref'; refKind: LabelKind; show?: 'full' | 'name' | 'code' })
  | (LineColumnBase & { kind: 'decimal'; decimal: MepDecimalKind })
  | (LineColumnBase & { kind: 'text'; maxLength: number })
  | (LineColumnBase & { kind: 'date' })
  /** Ô tích chọn dòng (`FormControl<boolean>`): các ô khác của dòng dùng `when` để chỉ mở khi đã tích. */
  | (LineColumnBase & { kind: 'check' })
  | (LineColumnBase & {
      kind: 'select';
      /** Danh sách chung, hoặc theo từng dòng (đơn vị tính của mặt hàng); đọc tín hiệu bên trong hàm thì ô tự cập nhật. */
      options: readonly MepOption[] | ((line: FormGroup) => readonly MepOption[]);
      /** Giá trị là id: khi chỉ xem thì tên tra ở `/api/labels`. */
      refKind?: LabelKind;
    })
  | (LineColumnBase & {
      kind: 'progress';
      progress: (line: Record<string, unknown>) => { done: string; total: string };
    })
  | (LineColumnBase & { kind: 'display'; numeric?: boolean; text: (line: Record<string, unknown>) => string });

const isEditable = ({ kind }: MepLineColumn): boolean => kind !== 'display' && kind !== 'ref' && kind !== 'progress';

/** Ô đang có focus, và giá trị trước khi sửa để `Esc` trả lại. */
interface OpenCell {
  control: AbstractControl;
  value: unknown;
  dirty: boolean;
}

const DECIMAL_FORMAT: Readonly<Record<MepDecimalKind, (value: string) => string>> = {
  money: formatVnd,
  quantity: formatQuantity,
  unitPrice: formatUnitPrice,
  percent: formatQuantity,
  integer: formatVnd,
  factor: formatFactor,
};

/**
 * Bảng dòng hàng của chứng từ, nhập được hoàn toàn bằng bàn phím:
 *
 * | Phím | Tác dụng |
 * |---|---|
 * | `Tab`, `Shift+Tab` | Sang ô kế, về ô trước |
 * | `Enter` | Xuống ô cùng cột ở dòng dưới; ở dòng cuối thì thêm dòng mới (dòng cuối còn trống thì thôi) |
 * | `Ctrl+Delete` | Xóa dòng đang đứng |
 * | `Esc` | Trả ô về giá trị trước khi sửa |
 *
 * Danh sách gợi ý của ô chọn đang mở thì `Enter` và `Esc` thuộc về nó (chọn, đóng).
 *
 * `lines` là `FormArray` các `FormGroup` do màn hình tạo bằng `createLine`. Điền sẵn ô khác khi người dùng chọn mặt hàng là việc của màn
 * hình: nghe `valueChanges` của ô mặt hàng, và chỉ điền ô `pristine` để không đè số người dùng đã gõ. `readonly` thì hiện chữ thay ô nhập.
 */
@Component({
  selector: 'mep-line-grid',
  imports: [
    ReactiveFormsModule,
    MepDateInput,
    MepDecimalInput,
    MepField,
    MepFieldError,
    MepLookup,
    MepProgress,
    MepRef,
    MepSelect,
    MepTextInput,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '(keydown)': 'onKey($event)',
    '(focusin)': 'onFocus($event)',
  },
  template: `
    <div class="mep-lines">
      <table [attr.aria-label]="label()">
        <thead>
          <tr>
            <th class="mep-lines-no">#</th>
            @for (column of columns(); track column.field) {
              <th
                [style.width]="column.width ?? null"
                [style.min-width]="keepWidths() ? (column.width ?? null) : null"
                [class.mep-lines-numeric]="isNumeric(column)"
                [class.mep-lines-name]="!readonly() && isName(column)"
              >
                {{ column.header }}
                @if (column.required && !readonly()) {
                  <span class="mep-lines-required" aria-hidden="true">*</span>
                }
              </th>
            }
            @if (!readonly()) {
              <th class="mep-lines-tool"><span class="mep-visually-hidden">Xóa dòng</span></th>
            }
          </tr>
        </thead>
        <tbody>
          @for (line of rows(); track line; let row = $index) {
            @let note = rowNote()(line);
            <tr [class.mep-lines-marked]="note !== null">
              <td class="mep-lines-no">{{ numbers()?.[row] ?? row + 1 }}</td>
              @for (column of columns(); track column.field) {
                <td
                  [attr.data-row]="row"
                  [attr.data-field]="column.field"
                  [class.mep-lines-numeric]="isNumeric(column)"
                >
                  @if (column.kind === 'display') {
                    {{ column.text(line.getRawValue()) }}
                  } @else if (column.kind === 'progress') {
                    @let progress = column.progress(line.getRawValue());
                    <mep-progress [done]="progress.done" [total]="progress.total" />
                  } @else if (column.kind === 'ref') {
                    <mep-ref [kind]="column.refKind" [id]="textOf(line, column.field)" [show]="column.show" />
                  } @else if (column.kind === 'check') {
                    <input
                      type="checkbox"
                      class="mep-lines-check"
                      [formControl]="controlOf(line, column.field)"
                      [attr.aria-label]="column.header + ', dòng ' + (row + 1)"
                    />
                  } @else if (!readonly() && !applies(line, column)) {
                    <span class="mep-lines-none">—</span>
                  } @else if (readonly()) {
                    @if ((column.kind === 'lookup' || column.kind === 'select') && column.refKind; as refKind) {
                      <mep-ref
                        [kind]="refKind"
                        [id]="textOf(line, column.field)"
                        [show]="column.kind === 'select' ? 'name' : 'full'"
                      />
                    } @else {
                      {{ shown(line, column) }}
                    }
                  } @else {
                    <mep-field
                      [label]="column.header + ', dòng ' + (row + 1)"
                      [hiddenLabel]="true"
                      [required]="column.required === true"
                      [control]="controlOf(line, column.field)"
                    >
                      @switch (column.kind) {
                        @case ('lookup') {
                          @let source = column.forLine?.(line) ?? column;
                          <mep-lookup
                            [formControl]="controlOf(line, column.field)"
                            [search]="source.search"
                            [resolve]="source.resolve"
                            [appendToBody]="true"
                            [compact]="true"
                          />
                        }
                        @case ('decimal') {
                          <mep-decimal-input [formControl]="controlOf(line, column.field)" [kind]="column.decimal" />
                        }
                        @case ('date') {
                          <mep-date-input [formControl]="controlOf(line, column.field)" />
                        }
                        @case ('select') {
                          <mep-select
                            [formControl]="controlOf(line, column.field)"
                            [options]="optionsOf(line, column.options)"
                          />
                        }
                        @case ('text') {
                          <mep-text-input
                            [formControl]="controlOf(line, column.field)"
                            [maxLength]="column.maxLength"
                          />
                        }
                      }
                    </mep-field>
                    @if (column.warning?.(line); as text) {
                      <p class="mep-lines-warning" role="status">{{ text }}</p>
                    }
                  }
                </td>
              }
              @if (!readonly()) {
                <td class="mep-lines-tool">
                  @if (rowAction(); as action) {
                    <button
                      type="button"
                      class="mep-lines-remove"
                      tabindex="-1"
                      [attr.aria-label]="action.label + ' ' + (row + 1)"
                      [title]="action.label"
                      (click)="acted.emit(row)"
                    >
                      <i [class]="action.icon" aria-hidden="true"></i>
                    </button>
                  }
                  @if (canRemove()) {
                    <button
                      type="button"
                      class="mep-lines-remove"
                      tabindex="-1"
                      [attr.aria-label]="'Xóa dòng ' + (row + 1)"
                      title="Xóa dòng (Ctrl+Delete)"
                      (click)="remove(row)"
                    >
                      <i class="pi pi-trash" aria-hidden="true"></i>
                    </button>
                  }
                </td>
              }
            </tr>
            @if (note !== null) {
              <tr class="mep-lines-marked">
                <td></td>
                <td [attr.colspan]="columns().length + 1">{{ note }}</td>
              </tr>
            }
            @if (line.errors !== null) {
              <tr>
                <td></td>
                <td [attr.colspan]="columns().length + 1"><mep-field-error [control]="line" /></td>
              </tr>
            }
          } @empty {
            <tr>
              <td [attr.colspan]="columns().length + 2">Chưa có dòng nào</td>
            </tr>
          }
        </tbody>
      </table>
    </div>
    @if (!readonly() && canAdd()) {
      <button type="button" class="mep-link-button mep-lines-add" (click)="add()">+ Thêm dòng</button>
    }
  `,
  styles: `
    .mep-lines {
      overflow-x: auto;
    }
    table {
      width: 100%;
      border-collapse: collapse;
    }
    th,
    td {
      padding: 0.25rem 0.375rem;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
      text-align: left;
      vertical-align: top;
    }
    th {
      font-weight: 600;
      white-space: nowrap;
    }
    /* Cột tên nhận phần còn lại: hẹp quá thì cuộn ngang, đừng ép tên hàng còn vài chữ. */
    .mep-lines-name {
      min-width: 12rem;
    }
    .mep-lines-numeric {
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .mep-lines-no {
      width: 2rem;
      color: var(--p-text-muted-color, #64748b);
    }
    .mep-lines-tool {
      width: 2rem;
      white-space: nowrap;
    }
    .mep-lines-check {
      width: 1.125rem;
      height: 1.125rem;
      margin: 0.5rem 0;
    }
    .mep-lines-none {
      color: var(--p-text-muted-color, #64748b);
    }
    .mep-lines-warning {
      max-width: 16rem;
      margin: 0.25rem 0 0;
      color: var(--p-orange-900, #7c2d12);
      font-size: 0.875rem;
      text-align: left;
    }
    .mep-lines-marked > td {
      background: var(--p-orange-50, #fff7ed);
    }
    .mep-lines-required {
      color: var(--p-red-600, #dc2626);
    }
    .mep-lines-remove {
      padding: 0.5rem;
      border: 0;
      background: none;
      color: var(--p-text-muted-color, #64748b);
      cursor: pointer;
    }
    .mep-lines-add {
      margin-top: 0.5rem;
    }
  `,
})
export class MepLineGrid {
  readonly lines = input.required<FormArray<FormGroup>>();
  readonly columns = input.required<readonly MepLineColumn[]>();
  /** Tạo một dòng trống với giá trị mặc định. */
  readonly createLine = input.required<() => FormGroup>();
  readonly label = input('Các dòng');
  readonly readonly = input(false);
  /** Tắt khi dòng chỉ lấy từ chứng từ nguồn: không có nút thêm, `Enter` ở dòng cuối không làm gì. */
  readonly canAdd = input(true);
  /** Bảng nhiều cột: giữ đúng bề rộng đã khai và cuộn ngang, thay vì ép cột còn vài chữ. */
  readonly keepWidths = input(false);
  /** Tắt khi mọi dòng phải giữ nguyên (ghi giá cho các dòng đã hỏi): không có nút xóa, `Ctrl+Delete` không làm gì. */
  readonly canRemove = input(true);
  readonly rowAction = input<MepRowAction | null>(null);
  /** Số thứ tự của từng dòng khi bảng chỉ là một phần của danh sách dài; không có thì đánh từ 1. */
  readonly numbers = input<readonly number[] | null>(null);
  /** Câu nhắc về cả dòng, hiện ngay dưới dòng và tô nền: tồn vừa đổi, lõi từ chối dòng này. */
  readonly rowNote = input<(line: FormGroup) => string | null>(() => null);
  /** Bấm `rowAction` ở một dòng (thứ tự từ 0). */
  readonly acted = output<number>();

  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);
  /** Nhịp theo sự kiện của `FormArray` (thêm, xóa, đổi giá trị): form không phải tín hiệu. */
  private readonly tick = signal(0);
  private open: OpenCell | null = null;

  protected readonly rows = computed(() => {
    this.tick();
    return [...this.lines().controls];
  });

  constructor() {
    effect((onCleanup) => {
      const subscription = this.lines().events.subscribe(() => this.tick.update((value) => value + 1));
      onCleanup(() => subscription.unsubscribe());
    });
  }

  protected isName({ kind, width }: MepLineColumn): boolean {
    return width === undefined && (kind === 'lookup' || kind === 'ref');
  }

  protected isNumeric(column: MepLineColumn): boolean {
    return (
      column.kind === 'decimal' || column.kind === 'progress' || (column.kind === 'display' && column.numeric === true)
    );
  }

  protected applies(line: FormGroup, column: MepLineColumn): boolean {
    this.tick();
    return column.when?.(line) ?? true;
  }

  protected controlOf(line: FormGroup, field: string): FormControl {
    const control = line.controls[field];
    if (!(control instanceof FormControl)) {
      throw new Error(`Dòng của mep-line-grid thiếu ô "${field}".`);
    }
    return control;
  }

  protected optionsOf(
    line: FormGroup,
    options: readonly MepOption[] | ((line: FormGroup) => readonly MepOption[]),
  ): readonly MepOption[] {
    return typeof options === 'function' ? options(line) : options;
  }

  protected textOf(line: FormGroup, field: string): string | null {
    const value: unknown = this.controlOf(line, field).value;
    return typeof value === 'string' && value !== '' ? value : null;
  }

  protected shown(line: FormGroup, column: MepLineColumn): string {
    const text = this.textOf(line, column.field);
    switch (column.kind) {
      case 'decimal':
        return renderFormatted(text, DECIMAL_FORMAT[column.decimal]).text;
      case 'date':
        return renderFormatted(text, formatViDate).text;
      case 'select':
        return this.optionsOf(line, column.options).find((option) => option.value === text)?.label ?? text ?? '';
      default:
        return text ?? '';
    }
  }

  protected add(): void {
    this.lines().push(this.createLine()());
    this.lines().markAsDirty();
    this.focusCell(this.lines().length - 1, this.firstField());
  }

  protected remove(row: number): void {
    const field = this.fieldAt(document.activeElement) ?? this.firstField();
    this.lines().removeAt(row);
    this.lines().markAsDirty();
    const last = this.lines().length - 1;
    if (last >= 0) {
      this.focusCell(Math.min(row, last), field);
    }
  }

  protected onFocus(event: FocusEvent): void {
    const cell = this.cellOf(event.target);
    if (cell === null) {
      return;
    }
    const control = this.controlOf(cell.line, cell.field);
    if (this.open?.control !== control) {
      this.open = { control, value: control.value as unknown, dirty: control.dirty };
    }
  }

  protected onKey(event: KeyboardEvent): void {
    const cell = this.readonly() ? null : this.cellOf(event.target);
    if (cell === null || event.isComposing || isPickingOption(event.target)) {
      return;
    }
    if (event.key === 'Enter') {
      event.preventDefault();
      this.goDown(cell);
    } else if (event.key === 'Delete' && event.ctrlKey && this.canRemove()) {
      event.preventDefault();
      this.remove(cell.row);
    } else if (event.key === 'Escape') {
      this.restore(event);
    }
  }

  private goDown(cell: { row: number; field: string; line: FormGroup }): void {
    const last = cell.row === this.lines().length - 1;
    if (!last) {
      this.focusCell(cell.row + 1, cell.field);
    } else if (this.canAdd() && !this.isBlank(cell.line)) {
      this.add();
    }
  }

  private restore(event: KeyboardEvent): void {
    const open = this.open;
    if (open === null || (open.control.value === open.value && open.control.valid)) {
      return;
    }
    event.preventDefault();
    event.stopPropagation();
    open.control.setValue(open.value);
    if (!open.dirty) {
      open.control.markAsPristine();
    }
  }

  /** Dòng còn y nguyên như lúc mới thêm. */
  private isBlank(line: FormGroup): boolean {
    const fresh = this.createLine()();
    return this.columns().every(
      (column) =>
        !isEditable(column) || this.controlOf(line, column.field).value === this.controlOf(fresh, column.field).value,
    );
  }

  private firstField(): string {
    return this.columns().find(isEditable)?.field ?? '';
  }

  /** Ô chứa một phần tử, hoặc `null` khi phần tử không nằm trong ô nhập nào của bảng. */
  private cellOf(target: EventTarget | null): { row: number; field: string; line: FormGroup } | null {
    const td = target instanceof Element ? target.closest('td[data-field]') : null;
    const field = td?.getAttribute('data-field') ?? null;
    const row = this.lines().controls.findIndex((_line, index) => String(index) === td?.getAttribute('data-row'));
    const line = this.lines().controls[row];
    const editable = this.columns().some((column) => column.field === field && isEditable(column));
    return field === null || line === undefined || !editable ? null : { row, field, line };
  }

  private fieldAt(element: Element | null): string | null {
    return this.cellOf(element)?.field ?? null;
  }

  private focusCell(row: number, field: string): void {
    afterNextRender(
      () => {
        const cell = this.host.querySelector(`td[data-row="${String(row)}"][data-field="${field}"]`);
        const target = cell?.querySelector<HTMLElement>('input, select');
        target?.focus();
        if (target instanceof HTMLInputElement) {
          target.select();
        }
      },
      { injector: this.injector },
    );
  }
}

/** Ô chọn đang mở danh sách gợi ý: `Enter`, `Esc` là của danh sách. */
function isPickingOption(target: EventTarget | null): boolean {
  return target instanceof Element && target.getAttribute('aria-expanded') === 'true';
}
