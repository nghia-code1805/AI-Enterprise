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
import type { JournalVoucherView, JournalVoucherWriteRequest } from '@api/generated';
import { LinesForm } from '@core/forms';
import { SessionStore } from '@core/session';
import { vietnamToday } from '@shared/dates';
import { compare, subtract } from '@shared/decimal/decimal';
import { formatVnd } from '@shared/format';
import { trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import { MepDateInput, MepField, MepLineColumn, MepLineGrid, MepLookup, MepMoney, MepTextInput } from '@ui';
import {
  isBlankLine,
  lineRequest,
  takesOrder,
  total,
  VoucherLine,
  voucherLine,
  VoucherLineStart,
  vndOf,
} from './voucher-lines';

/** Điều đã biết khi mở form lập mới: từ một dòng phí, lãi trên sao kê thì có sẵn ngày, đơn vị, diễn giải và hai dòng. */
export interface VoucherStart {
  orgUnitId: string | null;
  docDate: string | null;
  description: string | null;
  lines: readonly VoucherLineStart[];
}

const NOTHING_KNOWN: VoucherStart = { orgUnitId: null, docDate: null, description: null, lines: [] };

/** Các cột chỉ hiện khi cần: phần lớn phiếu không có đối tượng, lệnh sản xuất hay ngoại tệ. */
interface Extras {
  partner: boolean;
  order: boolean;
}

const asLine = (line: FormGroup): VoucherLine => line as VoucherLine;

/** Form phiếu kế toán, dùng cho cả lập mới (`voucher` là `null`) và sửa bản nháp. Bản nháp chưa cân vẫn lưu được. */
@Component({
  selector: 'mep-voucher-form',
  imports: [ReactiveFormsModule, MepDateInput, MepField, MepLineGrid, MepLookup, MepMoney, MepTextInput],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        <mep-field label="Đơn vị" required [control]="form.controls.orgUnitId">
          <mep-lookup
            formControlName="orgUnitId"
            placeholder="Gõ mã hoặc tên đơn vị"
            [search]="lookups.orgUnits"
            [resolve]="resolveOrgUnit"
          />
        </mep-field>
        <mep-field label="Ngày chứng từ" required [control]="form.controls.docDate">
          <mep-date-input formControlName="docDate" />
        </mep-field>
        <mep-field class="mep-form-wide" label="Diễn giải" required [control]="form.controls.description">
          <mep-text-input formControlName="description" [maxLength]="1000" />
        </mep-field>
      </div>
      <h2>Định khoản</h2>
      <p class="mep-voucher-options">
        <label
          ><input type="checkbox" [checked]="byUnit()" (change)="toggleUnits($event)" /> Dòng thuộc đơn vị khác với
          phiếu</label
        >
        <label><input type="checkbox" [checked]="foreign()" (change)="toggleForeign($event)" /> Có dòng ngoại tệ</label>
      </p>
      <mep-line-grid
        [keepWidths]="true"
        label="Định khoản"
        [lines]="lines"
        [columns]="columns()"
        [createLine]="newLine"
      />
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <dl class="mep-totals" data-testid="voucher-totals">
        <div>
          <dt>Tổng Nợ</dt>
          <dd><mep-money [value]="debit()" /></dd>
        </div>
        <div>
          <dt>Tổng Có</dt>
          <dd><mep-money [value]="credit()" /></dd>
        </div>
        <div>
          <dt>Lệch</dt>
          <dd [class.mep-voucher-off]="gap() !== null">{{ gap() ?? '0' }}</dd>
        </div>
      </dl>
      @if (gap() !== null) {
        <p class="mep-form-hint" role="status">Nợ và Có chưa bằng nhau: lưu nháp được, nhưng chưa gửi duyệt được.</p>
      }
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu nháp' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
  styles: `
    .mep-voucher-options {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem 1.5rem;
    }
    .mep-voucher-off {
      color: var(--p-red-600, #dc2626);
    }
  `,
})
export class VoucherForm extends LinesForm {
  /** Bản nháp đang sửa; `null` là lập mới. */
  readonly voucher = input<JournalVoucherView | null>(null);
  readonly start = input<VoucherStart>(NOTHING_KNOWN);
  readonly submitted = output<JournalVoucherWriteRequest>();

  protected override readonly lineNoun = 'dòng định khoản';
  protected override readonly maxLines = 500;

  protected readonly lookups = inject(Lookups);
  private readonly canSeeOrders = inject(SessionStore).can('manufacturing.order:read');
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly newLine = (): VoucherLine => voucherLine();

  protected readonly lines = new FormArray<VoucherLine>([]);
  protected readonly form = new FormGroup({
    orgUnitId: new FormControl<string | null>(null, Validators.required),
    docDate: new FormControl<string | null>(null, Validators.required),
    description: new FormControl<string | null>(null, trimmedLength(1, 1000)),
    lines: this.lines,
  });

  protected readonly debit = signal('0');
  protected readonly credit = signal('0');
  /** "1.000 (Nợ nhiều hơn)"; `null` khi hai bên bằng nhau. */
  protected readonly gap = computed(() => {
    const debit = this.debit();
    const credit = this.credit();
    const order = compare(debit, credit);
    return order === 0
      ? null
      : order > 0
        ? `${formatVnd(subtract(debit, credit))} (Nợ nhiều hơn)`
        : `${formatVnd(subtract(credit, debit))} (Có nhiều hơn)`;
  });

  private readonly extras = signal<Extras>(
    { partner: false, order: false },
    { equal: (a, b) => a.partner === b.partner && a.order === b.order },
  );
  protected readonly byUnit = signal(false);
  protected readonly foreign = signal(false);

  private readonly customer = { search: this.lookups.customers, resolve: this.lookups.resolve('CUSTOMER') };
  private readonly supplier = { search: this.lookups.suppliers, resolve: this.lookups.resolve('SUPPLIER') };

  protected readonly columns = computed<readonly MepLineColumn[]>(() => {
    const { partner, order } = this.extras();
    return [
      {
        field: 'accountCode',
        header: 'Tài khoản',
        kind: 'lookup',
        width: '15rem',
        required: true,
        search: this.lookups.accounts(),
        resolve: this.lookups.resolveAccount,
      },
      { field: 'debit', header: 'Nợ', kind: 'decimal', decimal: 'money', width: '10rem' },
      { field: 'credit', header: 'Có', kind: 'decimal', decimal: 'money', width: '10rem' },
      ...(partner ? [this.partnerColumn] : []),
      ...(order ? [this.orderColumn] : []),
      ...(this.foreign() ? this.foreignColumns : []),
      ...(this.byUnit() ? [this.unitColumn] : []),
      { field: 'description', header: 'Diễn giải của dòng', kind: 'text', maxLength: 500 },
    ];
  });

  private readonly partnerColumn: MepLineColumn = {
    field: 'partnerId',
    header: 'Khách hàng, nhà cung cấp',
    kind: 'lookup',
    width: '15rem',
    required: true,
    when: (line) => asLine(line).controls.partnerType.value !== null,
    forLine: (line) => (asLine(line).controls.partnerType.value === 'CUSTOMER' ? this.customer : this.supplier),
    ...this.customer,
  };
  private readonly orderColumn: MepLineColumn = {
    field: 'productionOrderId',
    header: 'Lệnh sản xuất',
    kind: 'lookup',
    width: '13rem',
    when: (line) => takesOrder(asLine(line).controls.accountCode.value),
    search: this.lookups.productionOrders,
    resolve: this.lookups.resolve('DOCUMENT'),
  };
  private readonly unitColumn: MepLineColumn = {
    field: 'orgUnitId',
    header: 'Đơn vị của dòng',
    kind: 'lookup',
    width: '13rem',
    search: this.lookups.orgUnits,
    resolve: this.resolveOrgUnit,
  };
  private readonly foreignColumns: readonly MepLineColumn[] = [
    { field: 'currency', header: 'Ngoại tệ', kind: 'text', maxLength: 3, width: '6rem' },
    { field: 'fxAmount', header: 'Số ngoại tệ', kind: 'decimal', decimal: 'quantity', width: '9rem' },
    {
      field: 'fxRate',
      header: 'Tỷ giá',
      kind: 'decimal',
      decimal: 'unitPrice',
      width: '8rem',
      warning: (line) => {
        const { debit, credit, fxAmount, fxRate } = asLine(line).getRawValue();
        const vnd = vndOf({ fxAmount, fxRate });
        const own = debit ?? credit;
        return vnd !== null && own !== null && compare(vnd, own) !== 0
          ? `Số tiền của dòng phải là ${formatVnd(vnd)}`
          : null;
      },
    },
  ];

  constructor() {
    super();
    this.form.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => this.count());
    effect(() => {
      const voucher = this.voucher();
      const start = this.start();
      untracked(() => this.fill(voucher, start));
    });
  }

  protected toggleUnits(event: Event): void {
    this.byUnit.set((event.target as HTMLInputElement).checked);
    if (!this.byUnit()) {
      this.lines.controls.forEach(({ controls }) => controls.orgUnitId.setValue(null));
    }
  }

  protected toggleForeign(event: Event): void {
    this.foreign.set((event.target as HTMLInputElement).checked);
    if (!this.foreign()) {
      for (const { controls } of this.lines.controls) {
        controls.currency.setValue(null);
        controls.fxAmount.setValue(null);
        controls.fxRate.setValue(null);
      }
    }
  }

  protected isBlank(line: FormGroup): boolean {
    return isBlankLine(asLine(line));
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
      lines: this.lines.controls.map(lineRequest),
    });
  }

  private count(): void {
    const lines = this.lines.controls;
    this.debit.set(total(lines, 'debit'));
    this.credit.set(total(lines, 'credit'));
    this.extras.set({
      partner: lines.some(({ controls }) => controls.partnerType.value !== null),
      // Không xem được lệnh thì không chọn được, chỉ giữ nguyên lệnh đã có trên bản nháp.
      order: lines.some(
        ({ controls }) =>
          takesOrder(controls.accountCode.value) && (this.canSeeOrders || controls.productionOrderId.value !== null),
      ),
    });
  }

  private fill(voucher: JournalVoucherView | null, start: VoucherStart): void {
    const known = voucher ?? start;
    this.lines.clear();
    this.form.reset({
      orgUnitId: known.orgUnitId ?? this.ownUnit('accounting.journal:create'),
      docDate: known.docDate ?? vietnamToday(),
      description: known.description,
    });
    for (const line of known.lines) {
      this.lines.push(voucherLine(line));
    }
    for (let missing = this.lines.length; voucher === null && missing < 2; missing++) {
      this.lines.push(voucherLine());
    }
    this.byUnit.set(voucher?.lines.some(({ orgUnitId }) => orgUnitId !== null) ?? false);
    this.foreign.set(voucher?.lines.some(({ currency }) => currency !== null) ?? false);
    this.count();
  }
}
