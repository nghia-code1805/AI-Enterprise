import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, untracked } from '@angular/core';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { RequisitionView, RfqCreateRequest, RfqUpdateRequest, RfqView } from '@api/generated';
import { itemColumns, MAX_NUMBER, SHOWN_ITEM_COLUMNS, PASTE_QUANTITY } from '@core/documents';
import { LinesForm } from '@core/forms';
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

type LineForm = FormGroup<Record<'itemId' | 'uomId' | 'quantity', FormControl<string | null>>>;

const MAX_CODE = 30;
const MAX_SUPPLIERS = 20;

/**
 * Form yêu cầu báo giá. Lập mới thì khai đủ; lập từ đề nghị mua thì hàng chép từ đề nghị; sửa thì chỉ đổi diễn giải, hạn trả lời và nơi hỏi
 * giá, vì các nơi đã báo theo đúng hàng ban đầu. Nơi đã báo giá thì không bỏ được.
 */
@Component({
  selector: 'mep-rfq-form',
  imports: [MepPasteLines, ReactiveFormsModule, MepDateInput, MepField, MepLineGrid, MepLookup, MepTextInput],
  providers: [ItemUnitsStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        @if (rfq() === null) {
          <mep-field label="Mã" required hint="Ví dụ HG-2026-01" [control]="form.controls.code">
            <mep-text-input formControlName="code" [maxLength]="maxCode" />
          </mep-field>
          <mep-field label="Đơn vị" required [control]="form.controls.orgUnitId">
            <mep-lookup
              formControlName="orgUnitId"
              placeholder="Gõ mã hoặc tên đơn vị"
              [search]="lookups.orgUnits"
              [resolve]="resolveOrgUnit"
            />
          </mep-field>
        }
        <mep-field label="Hạn trả lời" [control]="form.controls.responseDue">
          <mep-date-input formControlName="responseDue" />
        </mep-field>
        <mep-field class="mep-form-wide" label="Diễn giải" required [control]="form.controls.description">
          <mep-text-input formControlName="description" [maxLength]="1000" />
        </mep-field>
      </div>
      <h2>Nơi hỏi giá</h2>
      <ul class="mep-rfq-suppliers" formArrayName="supplierIds">
        @for (supplier of suppliers.controls; track supplier) {
          <li>
            <mep-field [label]="'Nhà cung cấp ' + ($index + 1)" required [control]="supplier">
              <mep-lookup
                placeholder="Gõ mã, tên hoặc mã số thuế"
                [formControlName]="$index"
                [search]="lookups.suppliers"
                [resolve]="resolveSupplier"
              />
            </mep-field>
            @if (supplier.disabled) {
              <span class="mep-muted">Đã báo giá</span>
            } @else if (suppliers.length > 1) {
              <button
                type="button"
                class="mep-link-button"
                [attr.aria-label]="'Bỏ nhà cung cấp ' + ($index + 1)"
                (click)="removeSupplier($index)"
              >
                Bỏ
              </button>
            }
          </li>
        }
      </ul>
      @if (suppliers.length < maxSuppliers) {
        <button type="button" class="mep-link-button" (click)="addSupplier()">+ Thêm nhà cung cấp</button>
      }
      <h2>Hàng cần hỏi giá</h2>
      @if (!linesFixed()) {
        <mep-paste-lines [columns]="pasteColumns" (added)="paste($event)" />
      }
      <mep-line-grid
        label="Hàng cần hỏi giá"
        [lines]="lines"
        [columns]="columns()"
        [createLine]="newLine"
        [readonly]="linesFixed()"
      />
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
  styles: `
    .mep-rfq-suppliers {
      display: grid;
      gap: 0.75rem;
      max-width: 40rem;
      margin: 0 0 0.5rem;
      padding: 0;
      list-style: none;
    }
    .mep-rfq-suppliers li {
      display: grid;
      grid-template-columns: minmax(0, 1fr) 6rem;
      gap: 0.75rem;
    }
    /* Ngang hàng với ô nhập, dưới nhãn của nó. */
    .mep-rfq-suppliers li > :last-child:not(mep-field) {
      place-self: start;
      margin-top: 1.75rem;
    }
  `,
})
export class RfqForm extends LinesForm {
  /** Yêu cầu đang sửa; `null` là lập mới. */
  readonly rfq = input<RfqView | null>(null);
  /** Đề nghị mua đã duyệt làm gốc cho yêu cầu mới. */
  readonly requisition = input<RequisitionView | null>(null);

  readonly created = output<RfqCreateRequest>();
  readonly changed = output<RfqUpdateRequest>();

  protected readonly lookups = inject(Lookups);
  private readonly units = inject(ItemUnitsStore);

  protected readonly maxCode = MAX_CODE;
  protected readonly maxSuppliers = MAX_SUPPLIERS;
  protected override readonly fieldOfCode = { 'MEP-PUR-RFQ-CODE-TAKEN': 'code' };
  protected readonly resolveSupplier = this.lookups.resolve('SUPPLIER');
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly pasteColumns = [PASTE_QUANTITY];
  protected readonly newLine = (): LineForm => this.line(null);

  protected readonly suppliers = new FormArray<FormControl<string | null>>([]);
  protected readonly lines = new FormArray<LineForm>([]);
  protected readonly form = new FormGroup({
    code: new FormControl<string | null>(null, trimmedLength(1, MAX_CODE)),
    orgUnitId: new FormControl<string | null>(null, Validators.required),
    responseDue: new FormControl<string | null>(null),
    description: new FormControl<string | null>(null, trimmedLength(1, 1000)),
    supplierIds: this.suppliers,
    lines: this.lines,
  });
  protected readonly linesFixed = computed(() => this.rfq() !== null || this.requisition() !== null);
  private readonly ownColumns: readonly MepLineColumn[] = itemColumns(this.lookups, this.units);
  protected readonly columns = computed(() => (this.linesFixed() ? SHOWN_ITEM_COLUMNS : this.ownColumns));

  constructor() {
    super();
    effect(() => {
      const rfq = this.rfq();
      const requisition = this.requisition();
      untracked(() => this.fill(rfq, requisition));
    });
  }

  protected paste(lines: readonly MepPastedLine[]): void {
    this.addPasted(
      lines.map(({ itemId, uomId, values }) => this.line({ itemId, uomId, quantity: values['quantity'] ?? null })),
    );
  }

  protected isBlank({ value }: FormGroup): boolean {
    const line = value as LineForm['value'];
    return !line.itemId && !line.quantity;
  }

  protected addSupplier(): void {
    this.suppliers.push(this.supplier(null));
  }

  protected removeSupplier(index: number): void {
    this.suppliers.removeAt(index);
    this.form.markAsDirty();
  }

  protected submit(): void {
    // Ô nơi hỏi giá bỏ trống thì bỏ qua, miễn là còn ít nhất một ô để báo lỗi.
    for (let i = this.suppliers.length - 1; i >= 0 && this.suppliers.length > 1; i--) {
      if (this.suppliers.at(i).value === null) {
        this.suppliers.removeAt(i);
      }
    }
    if (!this.complete()) {
      return;
    }
    const { code, orgUnitId, responseDue, description, supplierIds, lines } = this.form.getRawValue();
    const header = {
      description: description?.trim() ?? '',
      responseDue,
      supplierIds: supplierIds.map((id) => id ?? ''),
    };
    if (this.rfq() !== null) {
      this.changed.emit(header);
      return;
    }
    const requisitionId = this.requisition()?.id ?? null;
    this.created.emit({
      ...header,
      code: code?.trim() ?? '',
      orgUnitId: orgUnitId ?? '',
      requisitionId,
      lines:
        requisitionId === null
          ? lines.map(({ itemId, uomId, quantity }) => ({
              itemId: itemId ?? '',
              uomId: uomId ?? '',
              quantity: quantity ?? '',
            }))
          : null,
    });
  }

  private fill(rfq: RfqView | null, requisition: RequisitionView | null): void {
    this.suppliers.clear();
    this.lines.clear();
    this.form.reset({
      code: rfq?.code ?? (requisition?.docNo ? `HG-${requisition.docNo}`.slice(0, MAX_CODE) : null),
      orgUnitId: rfq?.orgUnitId ?? requisition?.orgUnitId ?? this.ownUnit('purchasing.rfq:create'),
      responseDue: rfq?.responseDue ?? null,
      description: rfq?.description ?? requisition?.description ?? null,
    });
    for (const { supplierId, quotes } of rfq?.suppliers ?? []) {
      const control = this.supplier(supplierId);
      if (quotes.length > 0) {
        control.disable();
      }
      this.suppliers.push(control);
    }
    if (this.suppliers.length === 0) {
      this.addSupplier();
    }
    for (const line of rfq?.lines ?? requisition?.lines ?? [null]) {
      this.lines.push(this.line(line));
    }
  }

  private supplier(id: string | null): FormControl<string | null> {
    return new FormControl(id, Validators.required);
  }

  private line(line: { itemId: string; uomId: string; quantity: string | null } | null): LineForm {
    const form: LineForm = new FormGroup({
      itemId: new FormControl(line?.itemId ?? null, Validators.required),
      uomId: new FormControl(line?.uomId ?? null, Validators.required),
      quantity: new FormControl(line?.quantity ?? null, [Validators.required, decimalRange('0.0001', MAX_NUMBER)]),
    });
    if (!this.linesFixed()) {
      this.units.follow(form.controls.itemId, form.controls.uomId);
    }
    return form;
  }
}
