import { ChangeDetectionStrategy, Component, effect, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { AbstractControl, FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type {
  LandedCostBasis,
  ServiceLinePurpose,
  SupplierInvoiceServiceLineView,
  SupplierInvoiceView,
  VatCategory,
} from '@api/generated';
import { isValidDecimal, sum } from '@shared/decimal/decimal';
import { decimalRange, trimmedLength } from '@shared/forms';
import { MepDecimalInput, MepField, MepLookup, MepMoney, MepSelect, MepTextInput } from '@ui';
import { MAX_NUMBER } from '../common/lines';
import { VAT_OPTIONS } from '../common/names';
import { headerControls, InvoiceEntry, InvoiceHeader } from './invoice-entry';
import { LandedReceipt, LandedReceipts } from './landed-receipts';

type LineForm = FormGroup<
  Record<
    'description' | 'purpose' | 'expenseAccount' | 'expenseOrgUnitId' | 'basis' | 'amount' | 'vatCategory',
    FormControl<string | null>
  > & { allocations: FormControl<readonly LandedReceipt[]> }
>;

/** Tài khoản chi phí mà lõi nhận cho dòng dịch vụ; 811 là chi phí thanh lý, nhượng bán tài sản. */
const EXPENSE_ACCOUNTS = ['627', '641', '642', '811'] as const;
const PURPOSES = [
  { value: 'EXPENSE', label: 'Chi phí của đơn vị' },
  { value: 'LANDED_COST', label: 'Giá trị hàng đã nhận' },
];

const isLanded = (line: LineForm): boolean => line.controls.purpose.value === 'LANDED_COST';

/** Cần ít nhất một lần nhận. */
const chosen = ({ value }: AbstractControl): { server: string } | null =>
  (value as readonly LandedReceipt[]).length === 0 ? { server: 'Chọn ít nhất một lần nhận hàng.' } : null;

/** Hóa đơn dịch vụ: mỗi dòng là chi phí của một đơn vị, hoặc chi phí mua hàng chia vào giá trị hàng đã nhận (ADR 0068). */
@Component({
  selector: 'mep-service-invoice-form',
  imports: [
    ReactiveFormsModule,
    InvoiceHeader,
    LandedReceipts,
    MepDecimalInput,
    MepField,
    MepLookup,
    MepMoney,
    MepSelect,
    MepTextInput,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <mep-invoice-header [controls]="form.controls" />
      <h2>Dịch vụ</h2>
      @for (row of rows(); track row) {
        <fieldset class="mep-form-block">
          <legend>Dịch vụ {{ $index + 1 }}</legend>
          <div class="mep-form-grid">
            <mep-field class="mep-form-wide" label="Nội dung" required [control]="row.controls.description">
              <mep-text-input [formControl]="row.controls.description" [maxLength]="500" />
            </mep-field>
            <mep-field label="Tính vào" required [control]="row.controls.purpose">
              <mep-select [formControl]="row.controls.purpose" [options]="purposes" />
            </mep-field>
            <mep-field label="Tiền, chưa thuế" required [control]="row.controls.amount">
              <mep-decimal-input [formControl]="row.controls.amount" kind="money" />
            </mep-field>
            <mep-field label="Thuế" required [control]="row.controls.vatCategory">
              <mep-select [formControl]="row.controls.vatCategory" [options]="vatOptions" />
            </mep-field>
            @if (row.controls.purpose.value !== 'LANDED_COST') {
              <mep-field label="Tài khoản chi phí" required [control]="row.controls.expenseAccount">
                <mep-lookup
                  [formControl]="row.controls.expenseAccount"
                  placeholder="627, 641, 642 hoặc 811"
                  [search]="accounts"
                  [resolve]="lookups.resolveAccount"
                />
              </mep-field>
              <mep-field label="Đơn vị chịu chi phí" required [control]="row.controls.expenseOrgUnitId">
                <mep-lookup
                  [formControl]="row.controls.expenseOrgUnitId"
                  placeholder="Gõ mã hoặc tên đơn vị"
                  [search]="lookups.orgUnits"
                  [resolve]="resolveOrgUnit"
                />
              </mep-field>
            }
          </div>
          @if (row.controls.purpose.value === 'LANDED_COST') {
            <mep-landed-receipts
              [control]="row.controls.allocations"
              [basis]="row.controls.basis"
              [orgUnitId]="orgUnitId()"
            />
          }
          @if (rows().length > 1) {
            <button type="button" class="mep-link-button" (click)="remove($index)">Bỏ dịch vụ này</button>
          }
        </fieldset>
      }
      <button type="button" class="mep-link-button" (click)="add()">+ Thêm dịch vụ</button>
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <p class="mep-form-total">Cộng tiền dịch vụ, chưa thuế: <mep-money [value]="total()" /></p>
      <p class="mep-form-hint">
        Vận chuyển, bốc xếp hàng mua thì chọn tính vào giá trị hàng đã nhận, không vào chi phí của đơn vị nào. Thuế giá
        trị gia tăng tính lúc lưu.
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
export class ServiceInvoiceForm extends InvoiceEntry {
  protected override readonly linesField = 'serviceLines';
  protected override readonly lineNoun = 'dịch vụ';

  protected readonly lines = new FormArray<LineForm>([]);
  protected readonly form = new FormGroup({ ...headerControls(), serviceLines: this.lines });
  /** Các dòng để vẽ; mảng mới mỗi khi một dòng đổi. */
  protected readonly rows = signal<readonly LineForm[]>([]);
  protected readonly orgUnitId = signal<string | null>(null);
  protected readonly purposes = PURPOSES;
  protected readonly vatOptions = VAT_OPTIONS;
  protected readonly accounts = this.lookups.accounts(...EXPENSE_ACCOUNTS);
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');

  constructor() {
    super();
    this.lines.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => this.follow());
    this.form.controls.orgUnitId.valueChanges.pipe(takeUntilDestroyed()).subscribe((unit) => {
      this.orgUnitId.set(unit);
      this.fillUnit('expenseOrgUnitId', unit);
    });
    effect(() => {
      const invoice = this.invoice();
      untracked(() => this.fill(invoice));
    });
  }

  protected isBlank({ value }: FormGroup): boolean {
    const { description, amount, allocations } = value as LineForm['value'];
    return !description?.trim() && !amount && (allocations ?? []).length === 0;
  }

  protected add(): void {
    this.lines.push(this.line());
    this.lines.markAsDirty();
  }

  protected remove(index: number): void {
    this.lines.removeAt(index);
    this.lines.markAsDirty();
  }

  /** Lỗi nằm ở một lần nhận trong danh sách chia thì hiện ở cả danh sách. */
  protected override fieldOf(field: string): string {
    return field.replace(/(\.allocations)\[.*$/, '$1');
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    const { serviceLines, ...header } = this.form.getRawValue();
    this.emit('SERVICE', header, {
      serviceLines: serviceLines.map((line) => {
        const landed = line.purpose === 'LANDED_COST';
        return {
          description: line.description?.trim() ?? '',
          purpose: line.purpose as ServiceLinePurpose,
          expenseAccount: landed ? null : line.expenseAccount,
          expenseOrgUnitId: landed ? null : line.expenseOrgUnitId,
          basis: landed ? (line.basis as LandedCostBasis) : null,
          // Tiền từng phần để trống: lõi chia hết từng đồng theo cách đã chọn.
          allocations: landed ? line.allocations.map(({ receiptLineId }) => ({ receiptLineId, amount: null })) : null,
          amount: line.amount ?? '',
          vatCategory: line.vatCategory as VatCategory,
        };
      }),
    });
  }

  private fill(invoice: SupplierInvoiceView | null): void {
    this.lines.clear();
    this.form.reset(this.headerOf(invoice));
    for (const line of invoice?.serviceLines ?? [undefined]) {
      this.lines.push(this.line(line));
    }
  }

  private line(line?: SupplierInvoiceServiceLineView): LineForm {
    const form: LineForm = new FormGroup({
      description: new FormControl<string | null>(line?.description ?? null, trimmedLength(1, 500)),
      purpose: new FormControl<string | null>(line?.purpose ?? 'EXPENSE', Validators.required),
      expenseAccount: new FormControl<string | null>(line?.expenseAccount ?? null, Validators.required),
      expenseOrgUnitId: new FormControl<string | null>(
        line === undefined ? this.form.controls.orgUnitId.value : line.expenseOrgUnitId,
        Validators.required,
      ),
      basis: new FormControl<string | null>(line?.basis ?? 'VALUE', Validators.required),
      amount: new FormControl<string | null>(line?.amount ?? null, [
        Validators.required,
        decimalRange('1', MAX_NUMBER),
      ]),
      vatCategory: new FormControl<string | null>(line?.vatCategory ?? 'STANDARD', Validators.required),
      allocations: new FormControl<readonly LandedReceipt[]>(
        (line?.allocations ?? []).map(({ receiptLineId, purchaseOrderId, receivedOn, itemId }) => ({
          receiptLineId,
          purchaseOrderId,
          receivedOn,
          itemId,
          kept: null,
        })),
        { nonNullable: true, validators: chosen },
      ),
    });
    const { purpose, expenseAccount, expenseOrgUnitId, basis, allocations } = form.controls;
    // Chỉ các ô của đúng loại dòng tham gia kiểm tra.
    const sync = () => {
      const landed = isLanded(form);
      const [used, unused] = landed
        ? [
            [basis, allocations],
            [expenseAccount, expenseOrgUnitId],
          ]
        : [
            [expenseAccount, expenseOrgUnitId],
            [basis, allocations],
          ];
      used.forEach((control) => control.enable({ emitEvent: false }));
      unused.forEach((control) => control.disable({ emitEvent: false }));
    };
    sync();
    purpose.valueChanges.subscribe(sync);
    return form;
  }

  private follow(): void {
    const lines = this.lines.controls;
    this.total.set(
      sum(lines.map(({ controls: { amount } }) => amount.value ?? '0').filter((amount) => isValidDecimal(amount))),
    );
    this.rows.set([...lines]);
  }
}
