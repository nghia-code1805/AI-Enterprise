import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type {
  PurchaseOrderFromRequisitionRequest,
  PurchaseOrderView,
  PurchaseOrderWriteRequest,
  RequisitionView,
} from '@api/generated';
import {
  itemColumns,
  MAX_NUMBER,
  SHOWN_ITEM_COLUMNS,
  PASTE_DISCOUNT_AMOUNT,
  PASTE_QUANTITY,
  PASTE_UNIT_PRICE,
} from '@core/documents';
import { LinesForm } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { compare } from '@shared/decimal/decimal';
import { formatVnd } from '@shared/format';
import { decimalRange, trimmedLength } from '@shared/forms';
import { ItemUnitsStore, Lookups } from '@shared/lookups';
import {
  MepDateInput,
  MepField,
  MepLineColumn,
  MepLineGrid,
  MepLookup,
  MepMoney,
  MepTextInput,
  MepPastedLine,
  MepPasteLines,
} from '@ui';
import { lineAmount, totalAmount } from './order-amounts';

type LineForm = FormGroup<
  Record<'itemId' | 'uomId' | 'quantity' | 'unitPrice' | 'discountAmount' | 'expectedDate', FormControl<string | null>>
>;

const isZero = (price: string | null): boolean => price !== null && compare(price, '0') === 0;

/**
 * Form đơn mua: lập mới, sửa bản nháp, và lập từ đề nghị mua. Lập từ đề nghị thì lõi tự chép dòng, form chỉ hỏi mua của ai, nhận ở kho nào;
 * đơn giá điền ở bước sửa ngay sau đó.
 */
@Component({
  selector: 'mep-purchase-order-form',
  imports: [MepPasteLines, ReactiveFormsModule, MepDateInput, MepField, MepLineGrid, MepLookup, MepMoney, MepTextInput],
  providers: [ItemUnitsStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        <mep-field label="Nhà cung cấp" required [control]="form.controls.supplierId">
          <mep-lookup
            formControlName="supplierId"
            placeholder="Gõ mã, tên hoặc mã số thuế"
            [search]="lookups.suppliers"
            [resolve]="resolveSupplier"
          />
        </mep-field>
        <mep-field label="Kho nhận" required [control]="form.controls.warehouseId">
          <mep-lookup
            formControlName="warehouseId"
            placeholder="Gõ mã hoặc tên kho"
            [search]="lookups.warehouses"
            [resolve]="resolveWarehouse"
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
        <mep-field label="Ngày đơn" required [control]="form.controls.docDate">
          <mep-date-input formControlName="docDate" />
        </mep-field>
        <mep-field class="mep-form-wide" label="Diễn giải" required [control]="form.controls.description">
          <mep-text-input formControlName="description" [maxLength]="1000" />
        </mep-field>
      </div>
      <h2>Hàng mua</h2>
      @if (requisition() === null) {
        <mep-paste-lines [columns]="pasteColumns" (added)="paste($event)" />
      }
      <mep-line-grid
        label="Hàng mua"
        [lines]="lines"
        [columns]="columns()"
        [createLine]="newLine"
        [readonly]="requisition() !== null"
      />
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      @if (requisition() === null) {
        <p class="mep-form-total">Cộng tiền hàng, chưa thuế: <mep-money [value]="total()" /></p>
        <p class="mep-form-hint">
          Thuế giá trị gia tăng tính lúc lưu. <kbd>Enter</kbd> xuống dòng hoặc thêm dòng, <kbd>Ctrl</kbd>+<kbd
            >Delete</kbd
          >
          xóa dòng, <kbd>Esc</kbd> trả ô về số cũ.
        </p>
      } @else {
        <p class="mep-form-hint">Lưu xong thì điền đơn giá, sửa số lượng hoặc bớt dòng nếu cần.</p>
      }
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">
          {{ busy() ? 'Đang lưu…' : requisition() === null ? 'Lưu nháp' : 'Lập đơn và điền giá' }}
        </button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class OrderForm extends LinesForm {
  /** Đơn nháp đang sửa; `null` là lập mới. */
  readonly order = input<PurchaseOrderView | null>(null);
  /** Đề nghị mua đã duyệt làm gốc cho đơn mới. */
  readonly requisition = input<RequisitionView | null>(null);

  readonly submitted = output<PurchaseOrderWriteRequest>();
  readonly submittedFrom = output<PurchaseOrderFromRequisitionRequest>();

  protected readonly lookups = inject(Lookups);
  private readonly units = inject(ItemUnitsStore);

  protected readonly resolveSupplier = this.lookups.resolve('SUPPLIER');
  protected readonly resolveWarehouse = this.lookups.resolve('WAREHOUSE');
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly pasteColumns = [PASTE_QUANTITY, PASTE_UNIT_PRICE, PASTE_DISCOUNT_AMOUNT];
  protected readonly newLine = (): LineForm => this.line();

  protected readonly lines = new FormArray<LineForm>([]);
  protected readonly form = new FormGroup({
    supplierId: new FormControl<string | null>(null, Validators.required),
    warehouseId: new FormControl<string | null>(null, Validators.required),
    orgUnitId: new FormControl<string | null>(null, Validators.required),
    docDate: new FormControl<string | null>(null, Validators.required),
    description: new FormControl<string | null>(null, trimmedLength(1, 1000)),
    lines: this.lines,
  });
  protected readonly total = signal('0');

  private readonly ownColumns: readonly MepLineColumn[] = [
    ...itemColumns(this.lookups, this.units),
    {
      field: 'unitPrice',
      header: 'Đơn giá',
      kind: 'decimal',
      decimal: 'unitPrice',
      required: true,
      width: '10rem',
    },
    { field: 'discountAmount', header: 'Chiết khấu (đ)', kind: 'decimal', decimal: 'money', width: '9rem' },
    { field: 'expectedDate', header: 'Hẹn giao', kind: 'date', width: '10rem' },
    {
      field: 'amount',
      header: 'Tiền hàng',
      kind: 'display',
      numeric: true,
      width: '9rem',
      text: (line) => {
        const amount = lineAmount(line);
        return amount === null ? '—' : formatVnd(amount);
      },
    },
  ];
  protected readonly columns = computed(() =>
    this.requisition() === null
      ? this.ownColumns
      : [...SHOWN_ITEM_COLUMNS, { field: 'expectedDate', header: 'Cần trước ngày', kind: 'date' } as const],
  );

  constructor() {
    super();
    this.lines.valueChanges
      .pipe(takeUntilDestroyed())
      .subscribe(() => this.total.set(totalAmount(this.lines.getRawValue())));
    effect(() => {
      const order = this.order();
      const requisition = this.requisition();
      untracked(() => (requisition === null ? this.fill(order) : this.copy(requisition)));
    });
  }

  protected paste(lines: readonly MepPastedLine[]): void {
    this.addPasted(
      lines.map(({ itemId, uomId, values }) =>
        this.line({
          itemId,
          uomId,
          quantity: values['quantity'] ?? null,
          unitPrice: values['unitPrice'] ?? null,
          discountAmount: values['discountAmount'] ?? null,
          expectedDate: null,
        }),
      ),
    );
  }

  protected isBlank({ value }: FormGroup): boolean {
    const line = value as LineForm['value'];
    return !line.itemId && !line.quantity && !line.unitPrice && !line.discountAmount;
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    const value = this.form.getRawValue();
    const header = {
      supplierId: value.supplierId ?? '',
      warehouseId: value.warehouseId ?? '',
      orgUnitId: value.orgUnitId ?? '',
      docDate: value.docDate ?? '',
      description: value.description?.trim() ?? '',
    };
    const requisition = this.requisition();
    if (requisition !== null) {
      this.submittedFrom.emit({ ...header, requisitionId: requisition.id });
      return;
    }
    this.submitted.emit({
      ...header,
      lines: value.lines.map(({ itemId, uomId, quantity, unitPrice, discountAmount, expectedDate }) => ({
        itemId: itemId ?? '',
        uomId: uomId ?? '',
        quantity: quantity ?? '',
        unitPrice: unitPrice ?? '',
        discountAmount,
        expectedDate,
      })),
    });
  }

  private fill(order: PurchaseOrderView | null): void {
    this.lines.clear();
    this.form.reset({
      supplierId: order?.supplierId ?? null,
      warehouseId: order?.warehouseId ?? null,
      orgUnitId: order?.orgUnitId ?? this.ownUnit('purchasing.order:create'),
      docDate: order?.docDate ?? vietnamToday(),
      description: order?.description ?? null,
    });
    // Đơn lập từ đề nghị mua có đơn giá 0 nghĩa là chưa điền: để trống cho người mua phải nhập (vẫn nhập được 0).
    const unpriced = order !== null && order.requisitionId !== null && order.rfqId === null;
    // Thêm dòng sau `reset`: đặt lại dòng đã có thì đơn vị tính đã lưu bị thay bằng đơn vị cơ sở.
    for (const line of order?.lines ?? [undefined]) {
      this.lines.push(this.line(line, unpriced));
    }
  }

  private copy(requisition: RequisitionView): void {
    this.lines.clear();
    this.form.reset({
      orgUnitId: requisition.orgUnitId,
      docDate: vietnamToday(),
      description: requisition.description,
    });
    for (const { itemId, uomId, quantity, needDate } of requisition.lines) {
      const line = this.bare(itemId, uomId, quantity, needDate);
      // Lõi chép dòng với đơn giá 0.
      line.controls.unitPrice.setValue('0');
      this.lines.push(line);
    }
  }

  private line(
    line?: Readonly<
      Record<'itemId' | 'uomId' | 'quantity' | 'unitPrice' | 'discountAmount' | 'expectedDate', string | null>
    >,
    unpriced = false,
  ): LineForm {
    const form = this.bare(
      line?.itemId ?? null,
      line?.uomId ?? null,
      line?.quantity ?? null,
      line?.expectedDate ?? null,
    );
    const price = line?.unitPrice ?? null;
    form.controls.unitPrice.setValue(unpriced && isZero(price) ? null : price);
    const discount = line?.discountAmount ?? null;
    form.controls.discountAmount.setValue(isZero(discount) ? null : discount);
    this.units.follow(form.controls.itemId, form.controls.uomId);
    return form;
  }

  private bare(
    itemId: string | null,
    uomId: string | null,
    quantity: string | null,
    expectedDate: string | null,
  ): LineForm {
    return new FormGroup({
      itemId: new FormControl(itemId, Validators.required),
      uomId: new FormControl(uomId, Validators.required),
      quantity: new FormControl(quantity, [Validators.required, decimalRange('0.0001', MAX_NUMBER)]),
      unitPrice: new FormControl<string | null>(null, [Validators.required, decimalRange('0', MAX_NUMBER)]),
      discountAmount: new FormControl<string | null>(null, decimalRange('0', MAX_NUMBER)),
      expectedDate: new FormControl(expectedDate),
    });
  }
}
