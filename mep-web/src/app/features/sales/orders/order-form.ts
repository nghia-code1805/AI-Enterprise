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
import type { SalesOrderView, SalesOrderWriteRequest } from '@api/generated';
import { LinesForm } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { formatVnd } from '@shared/format';
import { trimmedLength } from '@shared/forms';
import { ItemUnitsStore, Lookups } from '@shared/lookups';
import { MepDateInput, MepField, MepLineColumn, MepLineGrid, MepLookup, MepMoney, MepTextInput } from '@ui';
import { lineAmount, totalAmount } from './order-amounts';
import { isBlankLine, lineRequest, OrderLineForm, OrderLines } from './order-lines';

/** Form đơn bán, dùng cho cả lập mới (`order` là `null`) và sửa bản nháp. Nhập được hoàn toàn bằng bàn phím. */
@Component({
  selector: 'mep-order-form',
  imports: [ReactiveFormsModule, MepDateInput, MepField, MepLineGrid, MepLookup, MepMoney, MepTextInput],
  providers: [ItemUnitsStore, OrderLines],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        <mep-field
          label="Khách hàng"
          required
          [control]="form.controls.customerId"
          [hint]="fromQuotation() ? 'Đơn lập từ báo giá nên không đổi được khách hàng.' : undefined"
        >
          <mep-lookup
            formControlName="customerId"
            placeholder="Gõ mã, tên hoặc mã số thuế"
            [search]="lookups.customers"
            [resolve]="resolveCustomer"
          />
        </mep-field>
        <mep-field label="Kho xuất" required [control]="form.controls.warehouseId">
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
        <mep-field label="Ngày giao dự kiến" [control]="form.controls.deliveryDate">
          <mep-date-input formControlName="deliveryDate" />
        </mep-field>
        <mep-field class="mep-form-wide" label="Diễn giải" required [control]="form.controls.description">
          <mep-text-input formControlName="description" [maxLength]="1000" />
        </mep-field>
      </div>
      <h2>Hàng bán</h2>
      <mep-line-grid label="Hàng bán" [lines]="lines" [columns]="columns" [createLine]="newLine" />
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
export class OrderForm extends LinesForm {
  /** Đơn nháp đang sửa; `null` là lập mới. */
  readonly order = input<SalesOrderView | null>(null);
  readonly submitted = output<SalesOrderWriteRequest>();

  protected readonly lookups = inject(Lookups);
  private readonly units = inject(ItemUnitsStore);
  private readonly orderLines = inject(OrderLines);

  protected readonly resolveCustomer = this.lookups.resolve('CUSTOMER');
  protected readonly resolveWarehouse = this.lookups.resolve('WAREHOUSE');
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly newLine = (): OrderLineForm => this.orderLines.create();

  protected readonly lines = new FormArray<OrderLineForm>([]);
  protected readonly form = new FormGroup({
    customerId: new FormControl<string | null>(null, Validators.required),
    warehouseId: new FormControl<string | null>(null, Validators.required),
    orgUnitId: new FormControl<string | null>(null, Validators.required),
    docDate: new FormControl<string | null>(null, Validators.required),
    deliveryDate: new FormControl<string | null>(null),
    description: new FormControl<string | null>(null, trimmedLength(1, 1000)),
    lines: this.lines,
  });

  protected readonly fromQuotation = computed(() => (this.order()?.quotationId ?? null) !== null);
  protected readonly total = signal('0');

  protected readonly columns: readonly MepLineColumn[] = [
    {
      field: 'itemId',
      header: 'Mặt hàng',
      kind: 'lookup',
      required: true,
      refKind: 'ITEM',
      search: this.lookups.stockedItems,
      resolve: this.lookups.resolve('ITEM'),
    },
    {
      field: 'uomId',
      header: 'ĐVT',
      kind: 'select',
      required: true,
      width: '8rem',
      refKind: 'UOM',
      options: (line) => this.units.options((line as OrderLineForm).controls.itemId.value),
    },
    { field: 'quantity', header: 'Số lượng', kind: 'decimal', decimal: 'quantity', required: true, width: '8rem' },
    { field: 'unitPrice', header: 'Đơn giá', kind: 'decimal', decimal: 'unitPrice', width: '10rem' },
    { field: 'discountPercent', header: 'CK %', kind: 'decimal', decimal: 'percent', width: '6rem' },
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

  constructor() {
    super();
    this.form.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => {
      const { customerId, docDate } = this.form.getRawValue();
      this.orderLines.setTerms({ customerId, docDate });
      this.total.set(totalAmount(this.lines.getRawValue()));
    });
    // Đơn chỉ đổi trong lúc sửa khi người dùng vừa lưu hoặc chọn tải lại (xem `withRecord`), nên chép lại là đúng.
    effect(() => {
      const order = this.order();
      untracked(() => this.fill(order));
    });
  }

  protected isBlank(line: FormGroup): boolean {
    return isBlankLine(line as OrderLineForm);
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    const value = this.form.getRawValue();
    this.submitted.emit({
      customerId: value.customerId ?? '',
      warehouseId: value.warehouseId ?? '',
      orgUnitId: value.orgUnitId ?? '',
      docDate: value.docDate ?? '',
      deliveryDate: value.deliveryDate,
      description: value.description?.trim() ?? '',
      lines: this.lines.controls.map(lineRequest),
    });
  }

  private fill(order: SalesOrderView | null): void {
    // Điều kiện tra giá có trước các dòng: chép dòng đã lưu vào form không phải là lý do để tra lại giá.
    const docDate = order?.docDate ?? vietnamToday();
    this.orderLines.setTerms({ customerId: order?.customerId ?? null, docDate });
    this.lines.clear();
    this.form.reset({
      customerId: order?.customerId ?? null,
      warehouseId: order?.warehouseId ?? null,
      orgUnitId: order?.orgUnitId ?? this.ownUnit('sales.order:create'),
      docDate,
      deliveryDate: order?.deliveryDate ?? null,
      description: order?.description ?? null,
    });
    // Thêm dòng sau `reset`: đặt lại một dòng đã có làm ô mặt hàng báo đổi, rồi đơn vị tính và giá đã lưu bị tra lại.
    for (const line of order?.lines ?? []) {
      this.lines.push(this.orderLines.create(line));
    }
    if (order === null) {
      this.lines.push(this.orderLines.create());
    }
    if (this.fromQuotation()) {
      this.form.controls.customerId.disable();
    } else {
      this.form.controls.customerId.enable();
    }
  }
}
