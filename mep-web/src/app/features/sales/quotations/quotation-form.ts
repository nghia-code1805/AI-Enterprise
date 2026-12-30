import { ChangeDetectionStrategy, Component, effect, inject, input, output, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { QuotationView, QuotationWriteRequest } from '@api/generated';
import { PASTE_DISCOUNT_PERCENT, PASTE_QUANTITY, PASTE_UNIT_PRICE } from '@core/documents';
import { LinesForm } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { trimmedLength } from '@shared/forms';
import { ItemUnitsStore, Lookups } from '@shared/lookups';
import {
  MepDateInput,
  MepField,
  MepLineGrid,
  MepLookup,
  MepMoney,
  MepTextInput,
  MepPastedLine,
  MepPasteLines,
} from '@ui';
import { totalAmount } from '../common/amounts';
import { pricedColumns } from '../common/priced-columns';
import { isBlankLine, lineRequest, PricedLineForm, PricedLines } from '../common/priced-lines';

/** Form báo giá, dùng cho cả lập mới (`quotation` là `null`) và sửa bản nháp. */
@Component({
  selector: 'mep-quotation-form',
  imports: [MepPasteLines, ReactiveFormsModule, MepDateInput, MepField, MepLineGrid, MepLookup, MepMoney, MepTextInput],
  providers: [ItemUnitsStore, PricedLines],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        <mep-field label="Khách hàng" required [control]="form.controls.customerId">
          <mep-lookup
            formControlName="customerId"
            placeholder="Gõ mã, tên hoặc mã số thuế"
            [search]="lookups.customers"
            [resolve]="resolveCustomer"
          />
        </mep-field>
        <mep-field label="Đơn vị" required [control]="form.controls.orgUnitId">
          <mep-lookup
            formControlName="orgUnitId"
            placeholder="Gõ mã hoặc tên đơn vị"
            [search]="lookups.orgUnits"
            [resolve]="resolveOrgUnit"
          />
        </mep-field>
        <mep-field label="Ngày báo giá" required [control]="form.controls.docDate">
          <mep-date-input formControlName="docDate" />
        </mep-field>
        <mep-field
          label="Có hiệu lực đến"
          [control]="form.controls.validUntil"
          hint="Để trống là không giới hạn. Quá ngày này thì không lập đơn bán theo báo giá được."
        >
          <mep-date-input formControlName="validUntil" />
        </mep-field>
        <mep-field class="mep-form-wide" label="Diễn giải" required [control]="form.controls.description">
          <mep-text-input formControlName="description" [maxLength]="1000" />
        </mep-field>
      </div>
      <h2>Hàng báo giá</h2>
      <mep-paste-lines [columns]="pasteColumns" (added)="paste($event)" />
      <mep-line-grid label="Hàng báo giá" [lines]="lines" [columns]="columns" [createLine]="newLine" />
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <p class="mep-form-total">Cộng tiền hàng, chưa thuế: <mep-money [value]="total()" /></p>
      <p class="mep-form-hint">
        Đơn giá để trống thì lấy theo bảng giá lúc lưu. Thuế giá trị gia tăng tính lúc lưu. <kbd>Enter</kbd> xuống dòng
        hoặc thêm dòng, <kbd>Ctrl</kbd>+<kbd>Delete</kbd> xóa dòng, <kbd>Esc</kbd> trả ô về số cũ.
      </p>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu nháp' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class QuotationForm extends LinesForm {
  /** Báo giá nháp đang sửa; `null` là lập mới. */
  readonly quotation = input<QuotationView | null>(null);
  readonly submitted = output<QuotationWriteRequest>();

  protected readonly lookups = inject(Lookups);
  private readonly units = inject(ItemUnitsStore);
  private readonly pricedLines = inject(PricedLines);

  protected readonly resolveCustomer = this.lookups.resolve('CUSTOMER');
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly pasteColumns = [PASTE_QUANTITY, PASTE_UNIT_PRICE, PASTE_DISCOUNT_PERCENT];
  protected readonly newLine = (): PricedLineForm => this.pricedLines.create();

  protected readonly lines = new FormArray<PricedLineForm>([]);
  protected readonly form = new FormGroup({
    customerId: new FormControl<string | null>(null, Validators.required),
    orgUnitId: new FormControl<string | null>(null, Validators.required),
    docDate: new FormControl<string | null>(null, Validators.required),
    validUntil: new FormControl<string | null>(null),
    description: new FormControl<string | null>(null, trimmedLength(1, 1000)),
    lines: this.lines,
  });

  protected readonly total = signal('0');

  protected readonly columns = pricedColumns(this.lookups, this.units);

  constructor() {
    super();
    this.form.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => {
      const { customerId, docDate } = this.form.getRawValue();
      this.pricedLines.setTerms({ customerId, docDate });
      this.total.set(totalAmount(this.lines.getRawValue()));
    });
    // Báo giá chỉ đổi trong lúc sửa khi người dùng vừa lưu hoặc chọn tải lại (xem `withRecord`), nên chép lại là đúng.
    effect(() => {
      const quotation = this.quotation();
      untracked(() => this.fill(quotation));
    });
  }

  protected paste(lines: readonly MepPastedLine[]): void {
    this.addPasted(lines.map((line) => this.pricedLines.pasted(line)));
  }

  protected isBlank(line: FormGroup): boolean {
    return isBlankLine(line as PricedLineForm);
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    const value = this.form.getRawValue();
    this.submitted.emit({
      customerId: value.customerId ?? '',
      orgUnitId: value.orgUnitId ?? '',
      docDate: value.docDate ?? '',
      validUntil: value.validUntil,
      description: value.description?.trim() ?? '',
      lines: this.lines.controls.map(lineRequest),
    });
  }

  private fill(quotation: QuotationView | null): void {
    // Điều kiện tra giá có trước các dòng: chép dòng đã lưu vào form không phải là lý do để tra lại giá.
    const docDate = quotation?.docDate ?? vietnamToday();
    this.pricedLines.setTerms({ customerId: quotation?.customerId ?? null, docDate });
    this.lines.clear();
    this.form.reset({
      customerId: quotation?.customerId ?? null,
      orgUnitId: quotation?.orgUnitId ?? this.ownUnit('sales.quote:create'),
      docDate,
      validUntil: quotation?.validUntil ?? null,
      description: quotation?.description ?? null,
    });
    // Thêm dòng sau `reset`: đặt lại một dòng đã có làm ô mặt hàng báo đổi, rồi đơn vị tính và giá đã lưu bị tra lại.
    for (const line of quotation?.lines ?? [undefined]) {
      this.lines.push(this.pricedLines.create(line));
    }
  }
}
