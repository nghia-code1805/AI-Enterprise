import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  effect,
  inject,
  input,
  output,
  untracked,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { PriceListCreateRequest, PriceListView } from '@api/generated';
import { itemColumns, MAX_NUMBER, PASTE_UNIT_PRICE } from '@core/documents';
import { LinesForm } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { decimalRange, trimmedLength } from '@shared/forms';
import { ItemUnitsStore, Lookups } from '@shared/lookups';
import {
  MepDateInput,
  MepField,
  MepLineColumn,
  MepLineGrid,
  MepLookup,
  MepTextInput,
  MepPastedLine,
  MepPasteLines,
} from '@ui';

type LineForm = FormGroup<Record<'itemId' | 'uomId' | 'unitPrice', FormControl<string | null>>>;

/** Form bảng giá: lập mới (có thể chép từ một bảng khác) và sửa. Mã không đổi sau khi lập. */
@Component({
  selector: 'mep-price-list-form',
  imports: [MepPasteLines, ReactiveFormsModule, MepDateInput, MepField, MepLineGrid, MepLookup, MepTextInput],
  providers: [ItemUnitsStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        @if (priceList() === null) {
          <mep-field
            label="Mã bảng giá"
            required
            [control]="form.controls.code"
            hint="Ví dụ BG-2027. Không đổi được sau khi lưu."
          >
            <mep-text-input formControlName="code" [maxLength]="30" />
          </mep-field>
        }
        <mep-field label="Tên" required [control]="form.controls.name">
          <mep-text-input formControlName="name" [maxLength]="200" />
        </mep-field>
        <mep-field
          label="Khách hàng"
          [control]="form.controls.customerId"
          hint="Để trống là bảng giá chung. Bảng riêng của khách hàng được dùng trước bảng chung."
        >
          <mep-lookup
            formControlName="customerId"
            placeholder="Mọi khách hàng"
            [search]="lookups.customers"
            [resolve]="resolveCustomer"
          />
        </mep-field>
        <mep-field label="Hiệu lực từ" required [control]="form.controls.validFrom">
          <mep-date-input formControlName="validFrom" />
        </mep-field>
        <mep-field label="Hiệu lực đến" [control]="form.controls.validTo" hint="Để trống là chưa định ngày kết thúc.">
          <mep-date-input formControlName="validTo" />
        </mep-field>
      </div>
      <h2>Giá bán, chưa thuế</h2>
      <mep-paste-lines [columns]="pasteColumns" [max]="maxLines" (added)="paste($event)" />
      <!-- Bảng có thể dài hàng trăm dòng: đơn vị tính của dòng nào chỉ tải khi người dùng tới dòng đó. -->
      <mep-line-grid
        label="Giá bán"
        [lines]="lines"
        [columns]="columns"
        [createLine]="newLine"
        (focusin)="loadUnits($event)"
        (pointerover)="loadUnits($event)"
      />
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <p class="mep-form-hint">
        Một mặt hàng bán theo nhiều đơn vị tính thì mỗi đơn vị một dòng. <kbd>Enter</kbd> xuống dòng hoặc thêm dòng,
        <kbd>Ctrl</kbd>+<kbd>Delete</kbd> xóa dòng, <kbd>Esc</kbd> trả ô về số cũ.
      </p>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class PriceListForm extends LinesForm {
  /** Bảng giá đang sửa; `null` là lập mới. */
  readonly priceList = input<PriceListView | null>(null);
  /** Bảng giá làm gốc khi lập mới: chép khách hàng và các dòng, không chép mã, tên, thời hạn. */
  readonly template = input<PriceListView | null>(null);
  readonly submitted = output<PriceListCreateRequest>();

  protected readonly lookups = inject(Lookups);
  private readonly units = inject(ItemUnitsStore);
  private readonly destroyRef = inject(DestroyRef);

  protected override readonly fieldOfCode = { 'MEP-SAL-PRICE-LIST-CODE-TAKEN': 'code' };
  protected override readonly lineNoun = 'dòng giá';
  protected override readonly maxLines = 1000;

  protected readonly resolveCustomer = this.lookups.resolve('CUSTOMER');
  protected readonly pasteColumns = [{ ...PASTE_UNIT_PRICE, required: true }];
  protected readonly newLine = (): LineForm => this.line();
  protected readonly lines = new FormArray<LineForm>([]);
  protected readonly form = new FormGroup({
    code: new FormControl<string | null>(null, trimmedLength(1, 30)),
    name: new FormControl<string | null>(null, trimmedLength(1, 200)),
    customerId: new FormControl<string | null>(null),
    validFrom: new FormControl<string | null>(null, Validators.required),
    validTo: new FormControl<string | null>(null),
    lines: this.lines,
  });
  protected readonly columns: readonly MepLineColumn[] = [
    ...itemColumns(this.lookups, this.units).filter(({ field }) => field !== 'quantity'),
    { field: 'unitPrice', header: 'Đơn giá', kind: 'decimal', decimal: 'unitPrice', required: true, width: '12rem' },
  ];

  constructor() {
    super();
    // Bảng giá chỉ đổi trong lúc sửa khi người dùng vừa lưu hoặc chọn tải lại (xem `withRecord`), nên chép lại là đúng.
    effect(() => {
      const priceList = this.priceList();
      const template = this.template();
      untracked(() => this.fill(priceList, template));
    });
  }

  protected paste(lines: readonly MepPastedLine[]): void {
    this.addPasted(
      lines.map(({ itemId, uomId, values }) => this.line({ itemId, uomId, unitPrice: values['unitPrice'] ?? null })),
    );
  }

  protected isBlank({ value }: FormGroup): boolean {
    const line = value as LineForm['value'];
    return !line.itemId && !line.unitPrice;
  }

  protected loadUnits({ target }: Event): void {
    const row = (target as Element | null)?.closest('tr')?.querySelector<HTMLElement>('td[data-row]')?.dataset['row'];
    const itemId = this.lines.controls.find((_line, index) => String(index) === row)?.value.itemId ?? null;
    if (itemId !== null) {
      this.units.load(itemId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe();
    }
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    const value = this.form.getRawValue();
    this.submitted.emit({
      code: value.code?.trim() ?? '',
      name: value.name?.trim() ?? '',
      customerId: value.customerId,
      validFrom: value.validFrom ?? '',
      validTo: value.validTo,
      lines: value.lines.map(({ itemId, uomId, unitPrice }) => ({
        itemId: itemId ?? '',
        uomId: uomId ?? '',
        unitPrice: unitPrice ?? '',
      })),
    });
  }

  private fill(priceList: PriceListView | null, template: PriceListView | null): void {
    this.lines.clear();
    this.form.reset({
      code: priceList?.code ?? null,
      name: priceList?.name ?? null,
      customerId: (priceList ?? template)?.customerId ?? null,
      validFrom: priceList?.validFrom ?? vietnamToday(),
      validTo: priceList?.validTo ?? null,
    });
    // Thêm dòng sau `reset`, và một lần cho cả bảng: mỗi lần `push` là một lần vẽ lại.
    this.lines.push(((priceList ?? template)?.lines ?? [undefined]).map((line) => this.line(line)));
  }

  private line(line?: Readonly<Record<'itemId' | 'uomId' | 'unitPrice', string | null>>): LineForm {
    const form: LineForm = new FormGroup({
      itemId: new FormControl(line?.itemId ?? null, Validators.required),
      uomId: new FormControl(line?.uomId ?? null, Validators.required),
      unitPrice: new FormControl(line?.unitPrice ?? null, [Validators.required, decimalRange('0', MAX_NUMBER)]),
    });
    this.units.follow(form.controls.itemId, form.controls.uomId, true);
    return form;
  }
}
