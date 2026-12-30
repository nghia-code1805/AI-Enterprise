import { ChangeDetectionStrategy, Component, computed, effect, input, output, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type {
  CustomerView,
  SalesInvoiceLineView,
  SalesInvoiceReplacementRequest,
  SalesInvoiceView,
  VatCategory,
} from '@api/generated';
import { MAX_NUMBER, noLine, shownLines } from '@core/documents';
import type { ApiError } from '@core/errors';
import { LinesForm } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { compare, isValidDecimal } from '@shared/decimal/decimal';
import { VAT_CATEGORY } from '@shared/document';
import { formatQuantity, formatUnitPrice } from '@shared/format';
import { decimalRange, textOrNull, trimmedLength } from '@shared/forms';
import { MepDateInput, MepField, MepLineColumn, MepLineGrid, MepTextInput } from '@ui';
import { VAT_OPTIONS } from '../common/names';
import { IncomeLineForm, incomeLine, IncomeLinesEditor, incomeRequest, isBlankIncome } from './income-lines';

type LineForm = FormGroup<{
  deliveryLineId: FormControl<string>;
  itemId: FormControl<string>;
  quantity: FormControl<string>;
  oldPrice: FormControl<string>;
  oldVat: FormControl<VatCategory>;
  unitPrice: FormControl<string | null>;
  vatCategory: FormControl<string | null>;
}>;

const OLD_INCOME: readonly MepLineColumn[] = [
  { field: 'description', header: 'Nội dung', kind: 'text', maxLength: 500 },
  { field: 'unit', header: 'ĐVT', kind: 'text', maxLength: 50 },
  { field: 'quantity', header: 'Số lượng', kind: 'decimal', decimal: 'quantity' },
  { field: 'unitPrice', header: 'Đơn giá', kind: 'decimal', decimal: 'unitPrice' },
  { field: 'vatText', header: 'Thuế', kind: 'text', maxLength: 100 },
];

/**
 * Lập hóa đơn thay thế cho một hóa đơn đã phát hành mà sai (ADR 0069): bên trái là chỗ đang sai, bên phải là số sửa thành. Khách hàng, lần
 * giao và số lượng giữ nguyên.
 */
@Component({
  selector: 'mep-replacement-form',
  imports: [IncomeLinesEditor, MepDateInput, MepField, MepLineGrid, MepTextInput, ReactiveFormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let invoice = old();
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <h2>Người mua</h2>
      <table class="mep-compare" aria-label="So sánh người mua">
        <thead>
          <tr>
            <th></th>
            <th>Trên hóa đơn cũ</th>
            <th>Sửa thành</th>
          </tr>
        </thead>
        <tbody>
          <tr>
            <th scope="row">Mã số thuế</th>
            <td>{{ invoice.buyer?.taxCode ?? 'Không có' }}</td>
            <td [class.mep-changed]="taxCodeChanged()" data-testid="new-tax-code">
              {{ customer() === null ? 'Theo danh mục khách hàng' : (customer()?.taxCode ?? 'Không có') }}
            </td>
          </tr>
          <tr>
            <th scope="row">Tên</th>
            <td>{{ invoice.buyer?.name }}</td>
            <td>{{ customer()?.name ?? 'Theo danh mục khách hàng' }}</td>
          </tr>
        </tbody>
      </table>
      <p class="mep-form-hint">
        Người mua lấy theo danh mục khách hàng. Sai mã số thuế thì sửa ở danh mục trước. Chỉ sai tên, địa chỉ thì không
        lập lại hóa đơn mà thông báo cho người mua và cơ quan thuế.
      </p>
      <h2>{{ goods() ? 'Hàng bán' : 'Khoản thu' }}</h2>
      @if (goods()) {
        <mep-line-grid
          label="Hàng bán"
          [lines]="goodsLines"
          [columns]="columns"
          [createLine]="noLine"
          [canAdd]="false"
          [canRemove]="false"
        />
      } @else {
        <h3>Đang sai</h3>
        <mep-line-grid
          label="Khoản thu trên hóa đơn cũ"
          [lines]="oldIncome()"
          [columns]="oldIncomeColumns"
          [createLine]="noLine"
          [readonly]="true"
        />
        <h3>Sửa thành</h3>
        <mep-income-lines [lines]="incomeLines" />
      }
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      @if (unchanged()) {
        <p class="mep-note" data-testid="replacement-unchanged">
          Chưa có gì khác hóa đơn cũ về mã số thuế, nội dung, đơn giá hay thuế nên chưa gửi duyệt được.
        </p>
      }
      <h2>Lý do và thỏa thuận</h2>
      <div class="mep-form-grid">
        <mep-field class="mep-form-wide" label="Lý do thay thế" required [control]="form.controls.reason">
          <mep-text-input [formControl]="form.controls.reason" [maxLength]="500" />
        </mep-field>
        <mep-field
          label="Số văn bản thỏa thuận"
          [control]="form.controls.agreementNo"
          [hint]="needsAgreement() ? 'Người mua có mã số thuế nên phải có trước khi gửi duyệt' : ''"
        >
          <mep-text-input [formControl]="form.controls.agreementNo" [maxLength]="50" />
        </mep-field>
        <mep-field label="Ngày văn bản" [control]="form.controls.agreementDate">
          <mep-date-input [formControl]="form.controls.agreementDate" />
        </mep-field>
        <mep-field
          label="Ngày hóa đơn"
          required
          [control]="form.controls.docDate"
          hint="Thuế suất vẫn tính theo ngày của hóa đơn đầu tiên"
        >
          <mep-date-input [formControl]="form.controls.docDate" />
        </mep-field>
        <mep-field class="mep-form-wide" label="Diễn giải" required [control]="form.controls.description">
          <mep-text-input [formControl]="form.controls.description" [maxLength]="1000" />
        </mep-field>
      </div>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu nháp' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
  styles: `
    .mep-compare {
      width: 100%;
      max-width: 60rem;
      border-collapse: collapse;
    }
    .mep-compare th,
    .mep-compare td {
      padding: 0.5rem 0.75rem 0.5rem 0;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
      text-align: left;
      overflow-wrap: anywhere;
    }
    .mep-changed {
      font-weight: 600;
    }
  `,
})
export class ReplacementForm extends LinesForm {
  /** Hóa đơn đang sai. */
  readonly old = input.required<SalesInvoiceView>();
  /** Bản nháp hóa đơn thay thế đang sửa; `null` là lập mới. */
  readonly draft = input<SalesInvoiceView | null>(null);
  /** Người mua theo danh mục hiện nay; `null` khi không xem được danh mục. */
  readonly customer = input<CustomerView | null>(null);
  readonly submitted = output<SalesInvoiceReplacementRequest>();

  protected override readonly lineNoun = 'dòng';
  protected readonly noLine = noLine;
  protected readonly oldIncomeColumns = OLD_INCOME;
  protected readonly goodsLines = new FormArray<LineForm>([]);
  protected readonly incomeLines = new FormArray<IncomeLineForm>([]);
  protected readonly form = new FormGroup({
    reason: new FormControl<string | null>(null, trimmedLength(10, 500)),
    agreementNo: new FormControl<string | null>(null, trimmedLength(0, 50)),
    agreementDate: new FormControl<string | null>(null),
    docDate: new FormControl<string | null>(null, Validators.required),
    description: new FormControl<string | null>(null, trimmedLength(1, 1000)),
    lines: this.goodsLines,
    incomeLines: this.incomeLines,
  });

  protected readonly goods = computed(() => this.old().kind === 'GOODS');
  protected readonly oldIncome = computed(() =>
    shownLines(this.old().incomeLines.map((line) => ({ ...line, vatText: VAT_CATEGORY[line.vatCategory] }))),
  );
  protected readonly taxCodeChanged = computed(() => {
    const customer = this.customer();
    return customer !== null && customer.taxCode !== (this.old().buyer?.taxCode ?? null);
  });
  protected readonly needsAgreement = computed(
    () => (this.old().buyer?.taxCode ?? null) !== null || (this.customer()?.taxCode ?? null) !== null,
  );
  private readonly linesChanged = signal(false);
  /** Không biết người mua hiện nay thì không nói gì: lõi kiểm lúc gửi duyệt. */
  protected readonly unchanged = computed(
    () => this.customer() !== null && !this.taxCodeChanged() && !this.linesChanged(),
  );
  /** Dòng thứ mấy trên màn hình ứng với từng dòng đã gửi. */
  private sent: number[] = [];

  protected readonly columns: readonly MepLineColumn[] = [
    { field: 'itemId', header: 'Mặt hàng', kind: 'ref', refKind: 'ITEM' },
    { field: 'quantity', header: 'Số lượng', kind: 'display', numeric: true, width: '7rem', text: quantityOf },
    {
      field: 'oldPrice',
      header: 'Đơn giá đang sai',
      kind: 'display',
      numeric: true,
      width: '9rem',
      text: (line) => formatUnitPrice(line['oldPrice'] as string),
    },
    { field: 'unitPrice', header: 'Sửa thành', kind: 'decimal', decimal: 'unitPrice', required: true, width: '9rem' },
    {
      field: 'oldVat',
      header: 'Thuế đang sai',
      kind: 'display',
      width: '10rem',
      text: (line) => VAT_CATEGORY[line['oldVat'] as VatCategory],
    },
    {
      field: 'vatCategory',
      header: 'Sửa thành',
      kind: 'select',
      required: true,
      width: '14.5rem',
      options: VAT_OPTIONS,
    },
  ];

  constructor() {
    super();
    this.form.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => this.linesChanged.set(this.differs()));
    effect(() => {
      const old = this.old();
      const draft = this.draft();
      untracked(() => this.fill(old, draft));
    });
  }

  protected get lines(): FormArray<FormGroup> {
    return (this.goods() ? this.goodsLines : this.incomeLines) as unknown as FormArray<FormGroup>;
  }

  /** Hóa đơn thu nhập khác: lỗi nói về cả bảng dòng nằm ở `incomeLines`. */
  protected override showErrors(error: ApiError): void {
    super.showErrors(error);
    if (!this.goods()) {
      this.linesError.set(error.errors.find(({ field }) => field === 'incomeLines')?.message ?? null);
    }
  }

  protected isBlank(line: FormGroup): boolean {
    return !this.goods() && isBlankIncome(line as IncomeLineForm);
  }

  protected override fieldOf(field: string): string {
    return this.goods()
      ? field.replace(/^lines\[(\d+)\]/, (whole, index: string) => {
          const row = this.sent.find((_row, position) => String(position) === index);
          return row === undefined ? whole : `lines[${String(row)}]`;
        })
      : field;
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    const value = this.form.getRawValue();
    this.sent = this.goodsLines.controls.flatMap((line, index) => (lineDiffers(line) ? [index] : []));
    this.submitted.emit({
      docDate: value.docDate,
      description: value.description?.trim() ?? null,
      reason: value.reason?.trim() ?? '',
      agreementNo: textOrNull(value.agreementNo),
      agreementDate: value.agreementDate,
      // Chỉ gửi dòng có sửa: dòng khác giữ đúng thành tiền cũ.
      lines: this.goods()
        ? this.sent.map((row) => {
            const { deliveryLineId, unitPrice, vatCategory } = this.goodsLines.at(row).getRawValue();
            return { deliveryLineId, unitPrice: unitPrice ?? '', vatCategory: vatCategory as VatCategory };
          })
        : null,
      incomeLines: this.goods() ? null : this.incomeLines.controls.map(incomeRequest),
    });
  }

  private fill(old: SalesInvoiceView, draft: SalesInvoiceView | null): void {
    this.goodsLines.clear();
    this.incomeLines.clear();
    this.form.reset({
      reason: draft?.replacement?.reason ?? null,
      agreementNo: draft?.replacement?.agreementNo ?? null,
      agreementDate: draft?.replacement?.agreementDate ?? null,
      docDate: draft?.docDate ?? vietnamToday(),
      description: draft?.description ?? old.description,
    });
    const saved = new Map(draft?.lines.map((line) => [line.deliveryLineId, line]));
    this.goodsLines.push(old.lines.map((line) => goodsLine(line, saved.get(line.deliveryLineId) ?? line)));
    if (old.kind === 'OTHER_INCOME') {
      this.incomeLines.push((draft ?? old).incomeLines.map((line) => incomeLine(line)));
    }
    this.linesChanged.set(this.differs());
  }

  private differs(): boolean {
    if (this.goods()) {
      return this.goodsLines.controls.some(lineDiffers);
    }
    const before = this.old().incomeLines;
    return (
      before.length !== this.incomeLines.length ||
      this.incomeLines.controls.map(incomeRequest).some((line, index) => {
        const same = before[index];
        return (
          line.description !== same?.description ||
          line.unit !== same.unit ||
          line.vatCategory !== same.vatCategory ||
          !sameNumber(line.quantity, same.quantity) ||
          !sameNumber(line.unitPrice, same.unitPrice)
        );
      })
    );
  }
}

const sameNumber = (one: string, other: string): boolean => isValidDecimal(one) && compare(one, other) === 0;

function quantityOf(line: Record<string, unknown>): string {
  return formatQuantity(line['quantity'] as string);
}

const lineDiffers = (line: LineForm): boolean => {
  const { oldPrice, oldVat, unitPrice, vatCategory } = line.getRawValue();
  return vatCategory !== oldVat || !sameNumber(unitPrice ?? '', oldPrice);
};

function goodsLine(old: SalesInvoiceLineView, now: SalesInvoiceLineView): LineForm {
  const fixed = <T>(value: T) => new FormControl(value, { nonNullable: true });
  return new FormGroup({
    deliveryLineId: fixed(old.deliveryLineId),
    itemId: fixed(old.itemId),
    quantity: fixed(old.quantity),
    oldPrice: fixed(old.unitPrice),
    oldVat: fixed(old.vatCategory),
    unitPrice: new FormControl<string | null>(now.unitPrice, [Validators.required, decimalRange('0', MAX_NUMBER)]),
    vatCategory: new FormControl<string | null>(now.vatCategory, Validators.required),
  });
}
