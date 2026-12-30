import { ChangeDetectionStrategy, Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { ApiClient } from '@api/api-client';
import type { GoodsReceiptLineView, SupplierInvoiceLineView, SupplierInvoiceView } from '@api/generated';
import { MAX_NUMBER, noLine } from '@core/documents';
import { compare, divide, sum } from '@shared/decimal/decimal';
import { formatQuantity, formatUnitPrice, formatViDate, formatVnd } from '@shared/format';
import { decimalRange } from '@shared/forms';
import { MepLineColumn, MepLineGrid, MepMoney } from '@ui';
import { catchError, distinctUntilChanged, EMPTY, merge, of, Subject, switchMap, tap } from 'rxjs';
import { ReceiptLinesOf, receiptLines } from '../common/receipt-lines';
import { lineAmount } from '../orders/order-amounts';
import { headerControls, InvoiceEntry, InvoiceHeader } from './invoice-entry';
import { priceTolerance } from './invoice.store';
import { needsExtraLevel, PricedLine, provisionalOf, shownPercent, variancePercent } from './price-variance';

type LineForm = FormGroup<{
  picked: FormControl<boolean>;
  receiptLineId: FormControl<string>;
  receivedOn: FormControl<string>;
  purchaseOrderId: FormControl<string>;
  itemId: FormControl<string>;
  quantity: FormControl<string | null>;
  unitPrice: FormControl<string | null>;
}>;

const picked = (line: FormGroup): boolean => (line as LineForm).controls.picked.value;

/** Hóa đơn hàng hóa: tích các lần nhận có trên hóa đơn giấy, sửa số lượng và đơn giá theo giấy (TK-271, TK-272). */
@Component({
  selector: 'mep-goods-invoice-form',
  imports: [ReactiveFormsModule, InvoiceHeader, MepLineGrid, MepMoney],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <mep-invoice-header [controls]="form.controls" />
      <h2>Các lần nhận hàng</h2>
      @if (failed()) {
        <p class="mep-note" role="alert">
          Chưa tải được hàng đã nhận.
          <button type="button" class="mep-link-button" (click)="reload()">Thử lại</button>
        </p>
      } @else if (receipts() === null) {
        <p class="mep-form-hint" role="status">
          {{ loading() ? 'Đang tải hàng đã nhận…' : 'Chọn nhà cung cấp để thấy hàng đã nhận chưa có hóa đơn.' }}
        </p>
      } @else {
        @if (hint(); as text) {
          <p class="mep-form-hint" data-testid="receipts-hint">{{ text }}</p>
        }
        @if (rowCount() > 0) {
          <p>
            <button type="button" class="mep-link-button" (click)="pickAll(true)">Chọn hết</button>
            <button type="button" class="mep-link-button" (click)="pickAll(false)">Bỏ chọn hết</button>
          </p>
          <mep-line-grid
            label="Các lần nhận hàng"
            [lines]="lines"
            [columns]="columns"
            [createLine]="noLine"
            [canAdd]="false"
            [canRemove]="false"
          />
        }
      }
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <p class="mep-form-total">Cộng tiền hàng, chưa thuế: <mep-money [value]="total()" /></p>
      @if (extraLevel()) {
        <p class="mep-note" role="status" data-testid="invoice-variance">
          Có đơn giá lệch quá dung sai {{ toleranceText() }}% so với đơn mua: hóa đơn này cần thêm một cấp duyệt.
        </p>
      }
      <p class="mep-form-hint">
        Số lượng và đơn giá theo đơn vị cơ sở của mặt hàng, đơn giá chưa thuế. Thuế giá trị gia tăng tính lúc lưu.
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
    .mep-link-button + .mep-link-button {
      margin-left: 1rem;
    }
  `,
})
export class GoodsInvoiceForm extends InvoiceEntry {
  private readonly api = inject(ApiClient);

  protected readonly noLine = noLine;
  protected readonly lines = new FormArray<LineForm>([]);
  protected readonly form = new FormGroup({ ...headerControls(), lines: this.lines });

  /** Hàng đã nhận chưa lên hóa đơn của nhà cung cấp đang chọn; `null` là chưa tải. */
  protected readonly receipts = signal<readonly GoodsReceiptLineView[] | null>(null);
  protected readonly loading = signal(false);
  protected readonly failed = signal(false);
  protected readonly rowCount = signal(0);
  protected readonly hint = signal<string | null>(null);
  private readonly totalReceipts = signal(0);
  private readonly tolerance = signal<string | null>(null);
  private readonly priced = signal<readonly PricedLine[]>([]);
  protected readonly extraLevel = computed(() => needsExtraLevel(this.priced(), this.tolerance()));
  protected readonly toleranceText = computed(() => formatQuantity(this.tolerance() ?? '0'));

  private readonly again = new Subject<string | null>();
  /** Dòng thứ mấy trên màn hình ứng với từng dòng đã gửi: lõi báo lỗi theo dòng đã gửi. */
  private sent: number[] = [];

  protected readonly columns: readonly MepLineColumn[] = [
    { field: 'picked', header: 'Chọn', kind: 'check', width: '4rem' },
    {
      field: 'receivedOn',
      header: 'Ngày nhận',
      kind: 'display',
      width: '7rem',
      text: (line) => formatViDate(line['receivedOn'] as string),
    },
    { field: 'purchaseOrderId', header: 'Đơn mua', kind: 'ref', refKind: 'DOCUMENT', show: 'code', width: '10rem' },
    { field: 'itemId', header: 'Mặt hàng', kind: 'ref', refKind: 'ITEM' },
    {
      field: 'quantity',
      header: 'Số lượng',
      kind: 'decimal',
      decimal: 'quantity',
      required: true,
      width: '9rem',
      when: picked,
      warning: (line) => this.quantityNote(line as LineForm),
    },
    {
      field: 'unitPrice',
      header: 'Đơn giá',
      kind: 'decimal',
      decimal: 'unitPrice',
      required: true,
      width: '10rem',
      when: picked,
      warning: (line) => this.priceNote(line as LineForm),
    },
    {
      field: 'amount',
      header: 'Tiền hàng',
      kind: 'display',
      numeric: true,
      width: '9rem',
      text: (line) => {
        const amount = line['picked'] === true ? lineAmount(line) : null;
        return amount === null ? '—' : formatVnd(amount);
      },
    },
  ];

  constructor() {
    super();
    const { supplierId, orgUnitId } = this.form.controls;
    merge(supplierId.valueChanges.pipe(distinctUntilChanged()), this.again)
      .pipe(
        tap(() => {
          this.receipts.set(null);
          this.failed.set(false);
          this.showRows();
        }),
        switchMap((supplier) => {
          this.loading.set(supplier !== null);
          return supplier === null ? of(null) : this.load({ supplierId: supplier });
        }),
        takeUntilDestroyed(),
      )
      .subscribe((found) => {
        this.loading.set(false);
        this.receipts.set(found?.lines ?? null);
        this.totalReceipts.set(found?.total ?? 0);
        this.pickOnlyUnit();
        this.showRows();
      });
    orgUnitId.valueChanges.pipe(distinctUntilChanged(), takeUntilDestroyed()).subscribe(() => this.showRows());
    this.lines.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => this.follow());
    priceTolerance(this.api)
      .pipe(
        // Không biết dung sai thì chỉ mất lời báo trước; lõi vẫn tự quyết lúc gửi duyệt.
        catchError(() => EMPTY),
        takeUntilDestroyed(),
      )
      .subscribe((value) => this.tolerance.set(value));
    effect(() => {
      const invoice = this.invoice();
      untracked(() => {
        this.lines.clear();
        this.form.reset(this.headerOf(invoice));
        this.showRows();
      });
    });
  }

  protected isBlank(): boolean {
    return false;
  }

  protected reload(): void {
    this.again.next(this.form.controls.supplierId.value);
  }

  protected pickAll(on: boolean): void {
    this.lines.controls.forEach(({ controls }) => controls.picked.setValue(on));
    this.lines.markAsDirty();
  }

  protected submit(): void {
    const rows = this.lines.controls.flatMap((line, index) => (picked(line) ? [index] : []));
    const complete = this.complete();
    if (rows.length === 0) {
      this.linesError.set('Chọn ít nhất một lần nhận hàng.');
      return;
    }
    if (!complete) {
      return;
    }
    this.sent = rows;
    this.emit('GOODS', this.form.getRawValue(), {
      lines: rows.map((row) => {
        const { receiptLineId, quantity, unitPrice } = this.lines.at(row).getRawValue();
        return { receiptLineId, quantity: quantity ?? '', unitPrice: unitPrice ?? '' };
      }),
    });
  }

  protected override fieldOf(field: string): string {
    return field.replace(/^lines\[(\d+)\]/, (whole, index: string) => {
      const row = this.sent.find((_row, position) => String(position) === index);
      return row === undefined ? whole : `lines[${String(row)}]`;
    });
  }

  private load(of: ReceiptLinesOf) {
    return receiptLines(this.api, of).pipe(
      catchError(() => {
        this.loading.set(false);
        this.failed.set(true);
        return EMPTY;
      }),
    );
  }

  /** Nhà cung cấp chỉ có hàng ở một đơn vị thì điền sẵn đơn vị đó. */
  private pickOnlyUnit(): void {
    const [only, another] = new Set(this.receipts()?.map((line) => line.orgUnitId));
    if (this.form.controls.orgUnitId.value === null && only !== undefined && another === undefined) {
      this.form.controls.orgUnitId.setValue(only);
    }
  }

  /** Dựng lại các dòng theo nhà cung cấp và đơn vị đang chọn. Lập mới thì tích sẵn hết; sửa thì tích đúng các dòng đã lưu. */
  private showRows(): void {
    const { supplierId, orgUnitId } = this.form.getRawValue();
    const all = this.receipts();
    const mine = all?.filter((line) => line.orgUnitId === orgUnitId) ?? [];
    const invoice = this.invoice();
    const saved = savedLines(invoice, supplierId, orgUnitId);
    this.lines.clear();
    if (all !== null) {
      for (const receipt of mine) {
        const line = saved?.get(receipt.id);
        this.lines.push(this.line(receipt, saved === null || line !== undefined, line));
      }
      const open = new Set(mine.map(({ id }) => id));
      for (const line of saved?.values() ?? []) {
        if (!open.has(line.receiptLineId)) {
          this.lines.push(this.line(null, true, line));
        }
      }
    }
    this.rowCount.set(this.lines.length);
    this.hint.set(all === null ? null : this.hintOf(all, mine.length, orgUnitId));
    this.follow();
  }

  private hintOf(all: readonly GoodsReceiptLineView[], shown: number, orgUnitId: string | null): string | null {
    if (all.length === 0) {
      return 'Nhà cung cấp này không còn hàng nào chờ hóa đơn.';
    }
    if (orgUnitId === null) {
      return 'Nhà cung cấp này có hàng nhận ở nhiều đơn vị. Chọn đơn vị để thấy các lần nhận.';
    }
    if (shown < all.length) {
      return `Còn ${String(all.length - shown)} dòng hàng nhận ở đơn vị khác: lập hóa đơn riêng cho đơn vị đó.`;
    }
    return this.totalReceipts() > all.length
      ? `Hiện ${String(all.length)} dòng nhận sớm nhất trong ${String(this.totalReceipts())} dòng. Lập xong hóa đơn này rồi lập tiếp.`
      : null;
  }

  private line(receipt: GoodsReceiptLineView | null, on: boolean, saved?: SupplierInvoiceLineView): LineForm {
    const line: LineForm = new FormGroup({
      picked: new FormControl(on, { nonNullable: true }),
      receiptLineId: fixed(receipt?.id ?? saved?.receiptLineId),
      receivedOn: fixed(receipt?.receivedOn ?? saved?.receivedOn),
      purchaseOrderId: fixed(receipt?.purchaseOrderId ?? saved?.purchaseOrderId),
      itemId: fixed(receipt?.itemId ?? saved?.itemId),
      quantity: new FormControl(saved?.quantity ?? receipt?.remainingQuantity ?? null, [
        Validators.required,
        decimalRange('0.0001', MAX_NUMBER),
      ]),
      unitPrice: new FormControl(saved?.unitPrice ?? receipt?.unitPrice ?? null, [
        Validators.required,
        decimalRange('0', MAX_NUMBER),
      ]),
    });
    const { picked: check, quantity, unitPrice } = line.controls;
    // Dòng không chọn thì hai ô kia không tham gia kiểm tra.
    const sync = (chosen: boolean) =>
      [quantity, unitPrice].forEach((control) =>
        chosen ? control.enable({ emitEvent: false }) : control.disable({ emitEvent: false }),
      );
    sync(on);
    check.valueChanges.subscribe(sync);
    return line;
  }

  private follow(): void {
    const chosen = this.lines.controls.filter(picked).map((line) => line.getRawValue());
    this.total.set(sum(chosen.map((line) => lineAmount(line) ?? '0')));
    this.priced.set(chosen.map((line) => this.pricedLine(line)));
  }

  private pricedLine({ receiptLineId, quantity, unitPrice }: ReturnType<LineForm['getRawValue']>): PricedLine {
    const receipt = this.receipts()?.find(({ id }) => id === receiptLineId);
    return {
      quantity,
      unitPrice,
      provisionalAmount: receipt === undefined ? null : provisionalOf(receipt, quantity),
    };
  }

  private quantityNote(line: LineForm): string | null {
    const { receiptLineId, quantity } = line.getRawValue();
    const receipt = this.receipts()?.find(({ id }) => id === receiptLineId);
    if (receipt === undefined) {
      return 'Lần nhận này đã lên hóa đơn khác, hãy bỏ chọn.';
    }
    return quantity !== null && compare(quantity, receipt.remainingQuantity) !== 0
      ? `Chưa có hóa đơn: ${formatQuantity(receipt.remainingQuantity)}`
      : null;
  }

  /** Phần lệch so với đơn mua hiện ngay dưới ô đơn giá. */
  private priceNote(line: LineForm): string | null {
    const priced = this.pricedLine(line.getRawValue());
    const percent = variancePercent(priced);
    if (percent === null || priced.quantity === null || priced.provisionalAmount === null || isNothing(percent)) {
      return null;
    }
    if (percent === 'any') {
      return 'Đơn mua ghi giá 0';
    }
    const ordered = formatUnitPrice(divide(priced.provisionalAmount, priced.quantity, 4));
    return `Đơn mua ${ordered}, lệch ${shownPercent(percent)}`;
  }
}

const isNothing = (percent: string): boolean => percent !== 'any' && compare(percent, '0') === 0;
const fixed = (value: string | undefined) => new FormControl(value ?? '', { nonNullable: true });

/** Dòng của bản nháp đang sửa, khi vẫn giữ nhà cung cấp và đơn vị của nó; `null` là coi như lập mới. */
function savedLines(
  invoice: SupplierInvoiceView | null,
  supplierId: string | null,
  orgUnitId: string | null,
): Map<string, SupplierInvoiceLineView> | null {
  return invoice === null || invoice.supplierId !== supplierId || invoice.orgUnitId !== orgUnitId
    ? null
    : new Map(invoice.lines.map((line) => [line.receiptLineId, line]));
}
