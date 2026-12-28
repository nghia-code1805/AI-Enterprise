import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  Injector,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { SalesOrderView, SalesOrderWriteRequest } from '@api/generated';
import { ApiError, applyFieldErrors } from '@core/errors';
import { UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { vietnamToday } from '@shared/dates';
import { formatVnd } from '@shared/format';
import { trimmedLength } from '@shared/forms';
import { ItemUnitsStore, Lookups } from '@shared/lookups';
import { MepDateInput, MepField, MepLineColumn, MepLineGrid, MepLookup, MepMoney, MepTextInput } from '@ui';
import { lineAmount, totalAmount } from './order-amounts';
import { isBlankLine, lineRequest, OrderLineForm, OrderLines } from './order-lines';

/** Lõi nhận tối đa chừng này dòng mỗi đơn. */
const MAX_LINES = 200;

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
        <p class="mep-field-message" role="alert">{{ text }}</p>
      }
      <p class="mep-order-total">Cộng tiền hàng, chưa thuế: <mep-money [value]="total()" /></p>
      <p class="mep-order-hint">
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
  styles: `
    .mep-order-total {
      margin: 0.75rem 0 0;
      text-align: right;
      font-weight: 600;
    }
    .mep-order-hint {
      color: var(--p-text-muted-color, #64748b);
      font-size: 0.875rem;
    }
    .mep-field-message {
      color: var(--p-red-600, #dc2626);
    }
  `,
})
export class OrderForm {
  /** Đơn nháp đang sửa; `null` là lập mới. */
  readonly order = input<SalesOrderView | null>(null);
  readonly busy = input(false);
  /** Lỗi của lần lưu gần nhất, để đưa vào từng ô. */
  readonly error = input<ApiError | null>(null);

  readonly submitted = output<SalesOrderWriteRequest>();
  readonly cancelled = output();

  protected readonly lookups = inject(Lookups);
  private readonly units = inject(ItemUnitsStore);
  private readonly orderLines = inject(OrderLines);
  private readonly session = inject(SessionStore);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);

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
  protected readonly linesError = signal<string | null>(null);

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
    inject(UnsavedChanges).track(() => this.form.dirty, inject(DestroyRef));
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
    effect(() => {
      const error = this.error();
      if (error !== null) {
        untracked(() => this.showErrors(error));
      }
    });
  }

  /** Nội dung đã nằm ở lõi: rời trang không còn phải hỏi. */
  markSaved(): void {
    this.form.markAsPristine();
  }

  protected submit(): void {
    if (this.busy()) {
      return;
    }
    this.dropBlankLines();
    this.form.markAllAsTouched();
    this.linesError.set(
      this.lines.length === 0
        ? 'Đơn cần ít nhất một dòng hàng.'
        : this.lines.length > MAX_LINES
          ? `Mỗi đơn tối đa ${String(MAX_LINES)} dòng hàng.`
          : null,
    );
    if (this.form.invalid || this.linesError() !== null) {
      this.focusFirstError();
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
      orgUnitId: order?.orgUnitId ?? this.ownUnit(),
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

  /** Người chỉ được lập đơn ở đúng một đơn vị thì điền sẵn đơn vị đó. */
  private ownUnit(): string | null {
    const grants = this.session.me()?.grants.filter((grant) => grant.permission === 'sales.order:create') ?? [];
    const units = new Set(grants.map((grant) => grant.orgUnitId));
    const [only = null] = units;
    return units.size === 1 ? only : null;
  }

  private dropBlankLines(): void {
    for (let row = this.lines.length - 1; row >= 0; row--) {
      if (isBlankLine(this.lines.at(row))) {
        this.lines.removeAt(row);
      }
    }
  }

  private showErrors(error: ApiError): void {
    applyFieldErrors(this.form, error);
    this.linesError.set(error.errors.find((item) => item.field === 'lines')?.message ?? null);
    this.focusFirstError();
  }

  private focusFirstError(): void {
    afterNextRender(() => this.host.querySelector<HTMLElement>('[aria-invalid=true]')?.focus(), {
      injector: this.injector,
    });
  }
}
