import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  Injector,
  input,
  numberAttribute,
  output,
  signal,
  untracked,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type {
  ScanMatch,
  StockCountLineRequest,
  StockCountLineView,
  StockCountUpdateRequest,
  StockCountView,
} from '@api/generated';
import { MAX_NUMBER, noLine } from '@core/documents';
import { EntryForm, Refusal } from '@core/forms';
import { compare } from '@shared/decimal/decimal';
import { formatQuantity } from '@shared/format';
import { decimalRange, textOrNull, trimmedLength } from '@shared/forms';
import { ItemUnitsStore, Lookups } from '@shared/lookups';
import { MepDateInput, MepField, MepLineColumn, MepLineGrid, MepLinePager, MepTextInput } from '@ui';
import { catchError, map, Observable, of } from 'rxjs';
import { accepted, refused, ScanAnswer, ScanBox, scanName } from '../common/scan-box';
import { convert, UnitFactors } from '../common/unit-factors';
import { countedLine, plus } from './count-scan';
import { Counted, comparisonColumns, differenceOf, itemsOutOfStock, PAGE_SIZE, spotOf } from './count-lines';

type LineForm = FormGroup<
  Record<
    'itemId' | 'uomId' | 'locationId' | 'lotNo' | 'systemQuantity' | 'countedQuantity' | 'unitCost' | 'note',
    FormControl<string | null>
  >
>;

/** Lõi nhận tối đa chừng này dòng mỗi biên bản. */
const MAX_LINES = 5000;
/** Ô nhập được trên một dòng của danh sách; lỗi của lõi về ô khác thì hiện ở cả dòng. */
const ENTERED: ReadonlySet<string> = new Set(['countedQuantity', 'unitCost', 'note']);

const UNIT_COLUMN: MepLineColumn = {
  field: 'uomId',
  header: 'ĐVT',
  kind: 'ref',
  refKind: 'UOM',
  show: 'name',
  width: '5rem',
};
const COUNTED_COLUMN: MepLineColumn = {
  field: 'countedQuantity',
  header: 'Số đếm',
  kind: 'decimal',
  decimal: 'quantity',
  width: '7rem',
};
const NOTE_COLUMN: MepLineColumn = { field: 'note', header: 'Ghi chú', kind: 'text', maxLength: 500, width: '10rem' };

const isSurplus = (line: FormGroup): boolean => {
  const difference = differenceOf(line.getRawValue() as Counted);
  return difference !== null && compare(difference, '0') > 0;
};

/**
 * Nhập số đếm của cả biên bản. Danh sách chia trang 100 dòng nhưng lưu một lần: số đã nhập ở trang khác vẫn còn. Hàng tìm thấy mà không có
 * trong danh sách thì ghi ở bảng thứ hai.
 *
 * Mỗi trang là một `FormArray` riêng nằm trong `pages`: một `FormGroup` chỉ có một cha, nên không cắt lát từ một `FormArray` lớn được.
 */
@Component({
  selector: 'mep-count-form',
  imports: [ReactiveFormsModule, MepDateInput, MepField, MepLineGrid, MepLinePager, MepTextInput, ScanBox],
  providers: [ItemUnitsStore, UnitFactors],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        <mep-field label="Ngày kiểm kê" required [control]="form.controls.docDate">
          <mep-date-input formControlName="docDate" />
        </mep-field>
        <mep-field class="mep-form-wide" label="Ghi chú" [control]="form.controls.note">
          <mep-text-input formControlName="note" [maxLength]="500" />
        </mep-field>
      </div>
      <h2>Hàng cần đếm</h2>
      <p class="mep-count-tools">
        <span data-testid="count-progress">Đã đếm {{ counted() }}/{{ total() }} chỗ.</span>
        <label>
          <input type="checkbox" [checked]="showAll()" (change)="showAll.set(!showAll())" /> Hiện số hệ thống của mọi
          dòng
        </label>
      </p>
      <mep-scan-box
        hint="Mỗi lần quét cộng thêm một đơn vị tính của mã đó."
        [take]="scanned"
        [fits]="scanFits"
        [place]="bin()?.name ?? null"
        (placeCleared)="bin.set(null)"
      />
      <mep-line-pager [page]="page()" [size]="pageSize" [total]="total()" (pageChange)="open($event)" />
      <mep-line-grid
        label="Hàng cần đếm"
        [lines]="current()"
        [columns]="columns()"
        [createLine]="noLine"
        [canAdd]="false"
        [canRemove]="false"
        [numbers]="numbers()"
        [rowNote]="noteOf()"
      />
      <mep-line-pager [page]="page()" [size]="pageSize" [total]="total()" (pageChange)="open($event)" />
      <h2>Hàng tìm thấy ngoài danh sách</h2>
      <mep-line-grid
        label="Hàng tìm thấy ngoài danh sách"
        [lines]="extras"
        [columns]="extraColumns"
        [createLine]="newExtra"
      />
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <p class="mep-form-hint">
        Đếm theo đơn vị cơ sở. Chỗ không còn hàng thì nhập 0. Để trống là chưa đếm: lưu được, nhưng phải đếm đủ mới gửi
        duyệt được.
      </p>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu số đếm' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
  styles: `
    .mep-count-tools {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem 2rem;
    }
  `,
})
export class CountForm extends EntryForm {
  readonly count = input.required<StockCountView>();
  /** Chỗ để hàng cần xem lại và lý do. */
  readonly notes = input<ReadonlyMap<string, string>>(new Map());
  readonly submitted = output<StockCountUpdateRequest>();

  protected readonly lookups = inject(Lookups);
  private readonly units = inject(ItemUnitsStore);
  private readonly factors = inject(UnitFactors);
  private readonly renderer = inject(Injector);

  protected readonly pageSize = PAGE_SIZE;
  protected readonly noLine = noLine;
  protected readonly pages = new FormArray<FormArray<LineForm>>([]);
  protected readonly extras = new FormArray<LineForm>([]);
  protected readonly form = new FormGroup({
    docDate: new FormControl<string | null>(null, Validators.required),
    note: new FormControl<string | null>(null, trimmedLength(0, 500)),
    pages: this.pages,
    extras: this.extras,
  });
  protected readonly linesError = signal<string | null>(null);
  protected readonly showAll = signal(false);
  protected readonly page = signal(0);
  /** Ô mà các lần quét sau đang đếm. */
  protected readonly bin = signal<{ id: string; name: string } | null>(null);
  /** Nhịp theo form: form không phải tín hiệu. */
  private readonly tick = signal(0);
  private readonly noPage = new FormArray<LineForm>([]);

  protected readonly total = computed(() => this.count().lines.length);
  private readonly outOfStock = computed(() => itemsOutOfStock(this.count().lines));
  private readonly listed = computed(() => new Set(this.count().lines.map(({ itemId }) => itemId)));

  protected readonly current = computed(() => {
    this.tick();
    return this.pages.controls[this.page()] ?? this.noPage;
  });
  protected readonly numbers = computed(() =>
    this.current().controls.map((_line, row) => this.page() * PAGE_SIZE + row + 1),
  );
  protected readonly counted = computed(() => {
    this.tick();
    return this.pages.controls
      .flatMap(({ controls }) => controls)
      .filter((line) => line.controls.countedQuantity.value !== null).length;
  });
  protected readonly noteOf = computed(() => {
    const notes = this.notes();
    return (line: FormGroup): string | null => notes.get(spotOf((line as LineForm).getRawValue())) ?? null;
  });

  protected readonly columns = computed<readonly MepLineColumn[]>(() => [
    { field: 'locationId', header: 'Ô', kind: 'ref', refKind: 'LOCATION', show: 'code', width: '5rem' },
    { field: 'itemId', header: 'Mặt hàng', kind: 'ref', refKind: 'ITEM' },
    ...(this.count().lines.some(({ lotNo }) => lotNo !== null)
      ? ([
          {
            field: 'lotNo',
            header: 'Lô, serial',
            kind: 'display',
            text: ({ lotNo }) => (typeof lotNo === 'string' ? lotNo : ''),
          },
        ] satisfies MepLineColumn[])
      : []),
    UNIT_COLUMN,
    COUNTED_COLUMN,
    ...comparisonColumns(this.showAll),
    ...(this.outOfStock().size > 0
      ? [this.costColumn((line) => this.outOfStock().has(line.controls.itemId.value ?? '') && isSurplus(line))]
      : []),
    NOTE_COLUMN,
  ]);

  protected readonly extraColumns: readonly MepLineColumn[] = [
    {
      field: 'itemId',
      header: 'Mặt hàng',
      kind: 'lookup',
      required: true,
      refKind: 'ITEM',
      search: this.lookups.stockedItems,
      resolve: this.lookups.resolve('ITEM'),
    },
    UNIT_COLUMN,
    {
      field: 'locationId',
      header: 'Ô',
      kind: 'lookup',
      width: '10rem',
      refKind: 'LOCATION',
      search: this.lookups.locations(() => this.count().warehouseId),
      resolve: this.lookups.resolve('LOCATION'),
    },
    { field: 'lotNo', header: 'Lô, serial', kind: 'text', maxLength: 100, width: '9rem' },
    { ...COUNTED_COLUMN, required: true },
    // Mặt hàng còn tồn ở chỗ khác trong kho thì lõi tính theo giá bình quân.
    this.costColumn(({ controls }) => {
      const id = controls.itemId.value;
      return id !== null && (!this.listed().has(id) || this.outOfStock().has(id));
    }),
    NOTE_COLUMN,
  ];
  protected readonly newExtra = (): LineForm => this.extra();

  constructor() {
    super();
    this.form.events.pipe(takeUntilDestroyed()).subscribe(() => this.tick.update((value) => value + 1));
    // Biên bản chỉ đổi trong lúc sửa khi người dùng vừa lưu hoặc chọn tải lại (xem `withRecord`), nên chép lại là đúng.
    effect(() => {
      const count = this.count();
      untracked(() => this.fill(count));
    });
  }

  /** Quét tem ô thì các lần sau đếm ở ô đó; quét hàng, lô thì cộng một đơn vị vào đúng dòng của nó, ở trang nào cũng được. */
  protected readonly scanned = (match: ScanMatch): ScanAnswer | Observable<ScanAnswer> => {
    const { itemId, uomId, locationId, locationCode, warehouseId, warehouseCode } = match;
    if (match.kind === 'LOCATION') {
      if (warehouseId !== this.count().warehouseId || locationId === null) {
        return refused(`Ô ${locationCode ?? ''} thuộc kho ${warehouseCode ?? ''}, không phải kho đang kiểm kê.`);
      }
      this.bin.set({ id: locationId, name: `Ô ${locationCode ?? ''}` });
      return accepted(`Đang đếm ở ô ${locationCode ?? ''}.`);
    }
    if (itemId === null || uomId === null) {
      return refused('Mã này không chỉ ra mặt hàng nào.');
    }
    return this.factors.of(itemId).pipe(
      map((factors) => {
        const base = [...factors].find(([, factor]) => compare(factor, '1') === 0)?.[0];
        const step = base === undefined ? null : convert(factors, '1', uomId, base);
        return step === null
          ? refused(`Không đổi được ${match.uomName ?? 'đơn vị này'} ra đơn vị cơ sở. Nhập số bằng tay.`)
          : this.addCounted(match, step);
      }),
      catchError(() => of(refused(`Chưa tra được đơn vị tính của ${scanName(match)}. Quét lại.`))),
    );
  };
  protected readonly scanFits = ({ kind, warehouseId }: ScanMatch): boolean =>
    kind !== 'LOCATION' || warehouseId === this.count().warehouseId;

  private addCounted(match: ScanMatch, step: string): ScanAnswer {
    const bin = this.bin()?.id ?? null;
    const listed = countedLine(
      this.pages.controls.flatMap(({ controls }) => controls),
      match,
      bin,
    );
    if (listed !== null && 'ok' in listed) {
      return listed;
    }
    if (listed !== null) {
      const page = this.pages.controls.findIndex(({ controls }) => controls.includes(listed));
      this.open(page);
      return this.page() === page
        ? this.addOne(listed, step, match)
        : refused('Sửa ô đang sai ở trang này rồi quét lại.');
    }
    const extra = countedLine(this.extras.controls, match, bin);
    if (extra !== null && 'ok' in extra) {
      return extra;
    }
    let line = extra;
    if (line === null) {
      line = this.extra();
      line.controls.lotNo.setValue(match.lotNo);
      line.controls.locationId.setValue(bin);
      line.controls.itemId.setValue(match.itemId);
      this.extras.push(line);
    }
    const { ok, text } = this.addOne(line, step, match);
    return { ok, text: `${text} Không có trong danh sách nên ghi ở “Hàng tìm thấy ngoài danh sách”.` };
  }

  private addOne({ controls: { countedQuantity } }: LineForm, step: string, match: ScanMatch): ScanAnswer {
    const total = plus(countedQuantity.value, step);
    countedQuantity.setValue(total);
    countedQuantity.markAsDirty();
    return accepted(`${scanName(match)}: đã đếm ${formatQuantity(total)}.`);
  }

  /** Sang trang khác. Ô gõ sai mà bị gỡ khỏi màn hình thì mất chữ đang gõ: phải sửa xong mới sang được. */
  protected open(page: number): void {
    const { current } = this;
    if (current().invalid) {
      current().markAllAsTouched();
      this.focusError();
      return;
    }
    this.page.set(page);
  }

  protected submit(): void {
    for (let row = this.extras.length - 1; row >= 0; row--) {
      const { itemId, countedQuantity } = this.extras.at(row).getRawValue();
      if (itemId === null && countedQuantity === null) {
        this.extras.removeAt(row);
      }
    }
    const lines = [...this.pages.controls.flatMap(({ controls }) => controls), ...this.extras.controls];
    this.linesError.set(
      lines.length === 0
        ? 'Biên bản cần ít nhất một dòng.'
        : lines.length > MAX_LINES
          ? `Mỗi biên bản tối đa ${String(MAX_LINES)} dòng. Chia thành nhiều biên bản theo mặt hàng.`
          : null,
    );
    if (!this.complete() || this.linesError() !== null) {
      return;
    }
    const { docDate, note } = this.form.getRawValue();
    this.submitted.emit({ docDate: docDate ?? '', note: textOrNull(note), lines: lines.map(toRequest) });
  }

  /** Lõi đánh số dòng liền từ danh sách sang bảng thứ hai. */
  protected override fieldOf(field: string): string {
    const [, index, name] = /^lines\[(\d+)\]\.(\w+)$/.exec(field) ?? [];
    if (index === undefined || name === undefined) {
      return field;
    }
    let before = 0;
    for (const [page, { length }] of this.pages.controls.entries()) {
      const row = this.rowAt(index, before, length);
      if (row !== null) {
        return this.shows(page, row, name)
          ? `pages[${String(page)}][${row}].${name}`
          : `pages[${String(page)}][${row}]`;
      }
      before += length;
    }
    const row = this.rowAt(index, before, this.extras.length);
    return row === null ? field : `extras[${row}].${name}`;
  }

  /**
   * Angular xóa lỗi gắn tay khi vẽ một ô, nên phải sang trang có lỗi, vẽ xong rồi mới gắn. Lỗi ở các trang còn lại thì để lần lưu sau: gắn
   * bây giờ là mất lúc mở trang đó, mà form thì đã bị chặn vì chúng.
   */
  protected override showErrors({ code, detail, errors }: Refusal): void {
    this.linesError.set(errors.find(({ field }) => field === 'lines')?.message ?? null);
    const placed = errors.map((error) => ({ ...error, field: this.fieldOf(error.field) }));
    const pageOf = (field: string): string | undefined => /^pages\[(\d+)\]/.exec(field)?.[1];
    const wrong = placed.flatMap(({ field }) => pageOf(field) ?? []);
    const page = wrong.includes(String(this.page())) ? this.page() : numberAttribute(wrong[0], this.page());
    const shown = placed.filter(({ field }) => (pageOf(field) ?? String(page)) === String(page));
    this.page.set(page);
    afterNextRender(() => super.showErrors({ code, detail, errors: shown }), { injector: this.renderer });
  }

  /** Ô sai có thể nằm ở trang khác của danh sách. */
  protected override focusError(): void {
    if (this.current().valid) {
      const wrong = this.pages.controls.findIndex(({ invalid }) => invalid);
      if (wrong !== -1) {
        this.page.set(wrong);
      }
    }
    super.focusError();
  }

  /** Thứ tự của dòng `index` trong đoạn bắt đầu ở `before`, dạng chữ; `null` khi nằm ngoài đoạn. */
  private rowAt(index: string, before: number, length: number): string | null {
    for (let row = 0; row < length; row++) {
      if (String(before + row) === index) {
        return String(row);
      }
    }
    return null;
  }

  /** Ô `name` có đang nhập được ở dòng này không; ô không hiện mà mang lỗi thì người dùng không biết vì sao chưa lưu được. */
  private shows(page: number, row: string, name: string): boolean {
    const itemId = this.pages.at(page).get(row)?.get('itemId')?.value as string | null;
    return ENTERED.has(name) && (name !== 'unitCost' || this.outOfStock().has(itemId ?? ''));
  }

  private costColumn(when: (line: LineForm) => boolean): MepLineColumn {
    return {
      field: 'unitCost',
      header: 'Đơn giá',
      kind: 'decimal',
      decimal: 'unitPrice',
      width: '8rem',
      when: (line) => when(line as LineForm),
      warning: (line) =>
        line.value.unitCost === null && line.value.countedQuantity !== null
          ? 'Kho hết mặt hàng này thì phải có đơn giá.'
          : null,
    };
  }

  private fill({ docDate, note, lines }: StockCountView): void {
    this.pages.clear();
    this.extras.clear();
    this.page.set(0);
    this.form.reset({ docDate, note });
    for (let from = 0; from < lines.length; from += PAGE_SIZE) {
      this.pages.push(new FormArray(lines.slice(from, from + PAGE_SIZE).map((line) => this.line(line))), {
        emitEvent: false,
      });
    }
    this.form.markAsPristine();
    this.tick.update((value) => value + 1);
  }

  private line(line?: StockCountLineView): LineForm {
    return new FormGroup({
      itemId: new FormControl(line?.itemId ?? null),
      uomId: new FormControl(line?.baseUomId ?? null),
      locationId: new FormControl(line?.locationId ?? null),
      lotNo: new FormControl(line?.lotNo ?? null, trimmedLength(0, 100)),
      systemQuantity: new FormControl(line?.systemQuantity ?? null),
      countedQuantity: new FormControl(line?.countedQuantity ?? null, decimalRange('0', MAX_NUMBER)),
      unitCost: new FormControl(line?.unitCost ?? null, decimalRange('0', MAX_NUMBER)),
      note: new FormControl(line?.note ?? null, trimmedLength(0, 500)),
    });
  }

  private extra(): LineForm {
    const line = this.line();
    line.controls.itemId.addValidators(Validators.required);
    line.controls.countedQuantity.addValidators(Validators.required);
    line.updateValueAndValidity({ emitEvent: false });
    this.units.follow(line.controls.itemId, line.controls.uomId);
    return line;
  }
}

function toRequest(line: LineForm): StockCountLineRequest {
  const { itemId, locationId, lotNo, countedQuantity, unitCost, note } = line.getRawValue();
  return {
    itemId: itemId ?? '',
    locationId,
    lotNo: textOrNull(lotNo),
    countedQuantity,
    unitCost,
    note: textOrNull(note),
  };
}
