import { ChangeDetectionStrategy, Component, effect, inject, input, output, untracked } from '@angular/core';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { RequisitionLineView, RequisitionView, RequisitionWriteRequest } from '@api/generated';
import { itemColumns, MAX_NUMBER, PASTE_QUANTITY } from '@core/documents';
import { LinesForm } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { decimalRange, textOrNull, trimmedLength } from '@shared/forms';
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

type LineForm = FormGroup<Record<'itemId' | 'uomId' | 'quantity' | 'needDate' | 'note', FormControl<string | null>>>;

/** Form đề nghị mua, dùng cho lập mới (`requisition` là `null`) và sửa bản nháp. */
@Component({
  selector: 'mep-requisition-form',
  imports: [MepPasteLines, ReactiveFormsModule, MepDateInput, MepField, MepLineGrid, MepLookup, MepTextInput],
  providers: [ItemUnitsStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        <mep-field label="Bộ phận cần hàng" required [control]="form.controls.orgUnitId">
          <mep-lookup
            formControlName="orgUnitId"
            placeholder="Gõ mã hoặc tên bộ phận"
            [search]="lookups.orgUnits"
            [resolve]="resolveOrgUnit"
          />
        </mep-field>
        <mep-field label="Ngày đề nghị" required [control]="form.controls.docDate">
          <mep-date-input formControlName="docDate" />
        </mep-field>
        <mep-field class="mep-form-wide" label="Mua để làm gì" required [control]="form.controls.description">
          <mep-text-input formControlName="description" [maxLength]="1000" />
        </mep-field>
      </div>
      <h2>Hàng cần mua</h2>
      <mep-paste-lines [columns]="pasteColumns" (added)="paste($event)" />
      <mep-line-grid label="Hàng cần mua" [lines]="lines" [columns]="columns" [createLine]="newLine" />
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <p class="mep-form-hint">
        <kbd>Enter</kbd> xuống dòng hoặc thêm dòng, <kbd>Ctrl</kbd>+<kbd>Delete</kbd> xóa dòng, <kbd>Esc</kbd> trả ô về
        số cũ.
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
export class RequisitionForm extends LinesForm {
  readonly requisition = input<RequisitionView | null>(null);
  readonly submitted = output<RequisitionWriteRequest>();

  protected readonly lookups = inject(Lookups);
  private readonly units = inject(ItemUnitsStore);

  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly pasteColumns = [PASTE_QUANTITY];
  protected readonly newLine = (): LineForm => this.line();
  protected readonly lines = new FormArray<LineForm>([]);
  protected readonly form = new FormGroup({
    orgUnitId: new FormControl<string | null>(null, Validators.required),
    docDate: new FormControl<string | null>(null, Validators.required),
    description: new FormControl<string | null>(null, trimmedLength(1, 1000)),
    lines: this.lines,
  });
  protected readonly columns: readonly MepLineColumn[] = [
    ...itemColumns(this.lookups, this.units),
    { field: 'needDate', header: 'Cần trước ngày', kind: 'date', width: '10rem' },
    { field: 'note', header: 'Ghi chú', kind: 'text', maxLength: 500 },
  ];

  constructor() {
    super();
    effect(() => {
      const requisition = this.requisition();
      untracked(() => this.fill(requisition));
    });
  }

  protected paste(lines: readonly MepPastedLine[]): void {
    this.addPasted(
      lines.map(({ itemId, uomId, values }) =>
        this.line({ itemId, uomId, quantity: values['quantity'] ?? null, needDate: null, note: null }),
      ),
    );
  }

  protected isBlank({ value }: FormGroup): boolean {
    const line = value as LineForm['value'];
    return !line.itemId && !line.quantity && !line.note;
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    const { orgUnitId, docDate, description } = this.form.getRawValue();
    this.submitted.emit({
      orgUnitId: orgUnitId ?? '',
      docDate: docDate ?? '',
      description: description?.trim() ?? '',
      lines: this.lines.getRawValue().map(({ itemId, uomId, quantity, needDate, note }) => ({
        itemId: itemId ?? '',
        uomId: uomId ?? '',
        quantity: quantity ?? '',
        needDate,
        note: textOrNull(note),
      })),
    });
  }

  private fill(requisition: RequisitionView | null): void {
    this.lines.clear();
    this.form.reset({
      orgUnitId: requisition?.orgUnitId ?? this.ownUnit('purchasing.requisition:create'),
      docDate: requisition?.docDate ?? vietnamToday(),
      description: requisition?.description ?? null,
    });
    // Thêm dòng sau `reset`: đặt lại dòng đã có thì đơn vị tính đã lưu bị thay bằng đơn vị cơ sở.
    for (const line of requisition?.lines ?? [undefined]) {
      this.lines.push(this.line(line));
    }
  }

  private line(line?: Omit<RequisitionLineView, 'id' | 'lineNo' | 'quantity'> & { quantity: string | null }): LineForm {
    const form: LineForm = new FormGroup({
      itemId: new FormControl(line?.itemId ?? null, Validators.required),
      uomId: new FormControl(line?.uomId ?? null, Validators.required),
      quantity: new FormControl(line?.quantity ?? null, [Validators.required, decimalRange('0.0001', MAX_NUMBER)]),
      needDate: new FormControl(line?.needDate ?? null),
      note: new FormControl(line?.note ?? null, trimmedLength(0, 500)),
    });
    this.units.follow(form.controls.itemId, form.controls.uomId);
    return form;
  }
}
