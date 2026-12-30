import { ChangeDetectionStrategy, Component, effect, inject, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { ApiClient } from '@api/api-client';
import type { DeliveryLineView, SalesInvoiceLineView, SalesInvoiceView } from '@api/generated';
import { MAX_NUMBER, noLine } from '@core/documents';
import { compare } from '@shared/decimal/decimal';
import { formatQuantity, formatUnitPrice, formatViDate, formatVnd } from '@shared/format';
import { decimalRange } from '@shared/forms';
import { MepLineColumn, MepLineGrid, MepMoney } from '@ui';
import { catchError, distinctUntilChanged, EMPTY, merge, of, Subject, switchMap, tap } from 'rxjs';
import { lineAmount, totalAmount } from '../common/amounts';
import { headerControls, InvoiceEntry, InvoiceHeader } from './invoice-entry';
import { openDeliveries } from './invoice.store';

type LineForm = FormGroup<{
  picked: FormControl<boolean>;
  deliveryLineId: FormControl<string>;
  deliveredOn: FormControl<string>;
  salesOrderId: FormControl<string>;
  itemId: FormControl<string>;
  unitPrice: FormControl<string>;
  quantity: FormControl<string | null>;
}>;

const picked = (line: FormGroup): boolean => (line as LineForm).controls.picked.value;

/** Hóa đơn bán hàng: tích các lần giao đưa lên hóa đơn; số lượng sửa được, giá và thuế theo đơn bán (TK-271). */
@Component({
  selector: 'mep-goods-invoice-form',
  imports: [ReactiveFormsModule, InvoiceHeader, MepLineGrid, MepMoney],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <mep-sales-invoice-header [controls]="form.controls" />
      <h2>Các lần giao hàng</h2>
      @if (failed()) {
        <p class="mep-note" role="alert">
          Chưa tải được hàng đã giao.
          <button type="button" class="mep-link-button" (click)="reload()">Thử lại</button>
        </p>
      } @else if (deliveries() === null) {
        <p class="mep-form-hint" role="status">
          {{ loading() ? 'Đang tải hàng đã giao…' : 'Chọn khách hàng để thấy hàng đã giao chưa có hóa đơn.' }}
        </p>
      } @else {
        @if (hint(); as text) {
          <p class="mep-form-hint" data-testid="deliveries-hint">{{ text }}</p>
        }
        @if (rowCount() > 0) {
          <p>
            <button type="button" class="mep-link-button" (click)="pickAll(true)">Chọn hết</button>
            <button type="button" class="mep-link-button" (click)="pickAll(false)">Bỏ chọn hết</button>
          </p>
          <mep-line-grid
            label="Các lần giao hàng"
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
      <p class="mep-form-hint">
        Số lượng theo đơn vị cơ sở của mặt hàng. Đơn giá theo đơn bán, đã trừ chiết khấu; muốn đổi giá thì đổi ở đơn
        bán. Thuế giá trị gia tăng tính lúc lưu.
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

  /** Hàng đã giao chưa lên hóa đơn của khách hàng đang chọn; `null` là chưa tải. */
  protected readonly deliveries = signal<readonly DeliveryLineView[] | null>(null);
  protected readonly loading = signal(false);
  protected readonly failed = signal(false);
  protected readonly rowCount = signal(0);
  protected readonly hint = signal<string | null>(null);
  private readonly totalDeliveries = signal(0);
  private readonly again = new Subject<string | null>();
  /** Dòng thứ mấy trên màn hình ứng với từng dòng đã gửi: lõi báo lỗi theo dòng đã gửi. */
  private sent: number[] = [];

  protected readonly columns: readonly MepLineColumn[] = [
    { field: 'picked', header: 'Chọn', kind: 'check', width: '4rem' },
    {
      field: 'deliveredOn',
      header: 'Ngày giao',
      kind: 'display',
      width: '7rem',
      text: (line) => formatViDate(line['deliveredOn'] as string),
    },
    { field: 'salesOrderId', header: 'Đơn bán', kind: 'ref', refKind: 'DOCUMENT', width: '10rem' },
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
      kind: 'display',
      numeric: true,
      width: '9rem',
      text: (line) => formatUnitPrice(line['unitPrice'] as string),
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
    const { customerId, orgUnitId } = this.form.controls;
    merge(customerId.valueChanges.pipe(distinctUntilChanged()), this.again)
      .pipe(
        tap(() => {
          this.deliveries.set(null);
          this.failed.set(false);
          this.showRows();
        }),
        switchMap((customer) => {
          this.loading.set(customer !== null);
          return customer === null ? of(null) : this.load(customer);
        }),
        takeUntilDestroyed(),
      )
      .subscribe((found) => {
        this.loading.set(false);
        this.deliveries.set(found?.lines ?? null);
        this.totalDeliveries.set(found?.total ?? 0);
        this.pickOnlyUnit();
        this.showRows();
      });
    orgUnitId.valueChanges.pipe(distinctUntilChanged(), takeUntilDestroyed()).subscribe(() => this.showRows());
    this.lines.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => this.follow());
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
    this.again.next(this.form.controls.customerId.value);
  }

  protected pickAll(on: boolean): void {
    this.lines.controls.forEach(({ controls }) => controls.picked.setValue(on));
    this.lines.markAsDirty();
  }

  protected submit(): void {
    const rows = this.lines.controls.flatMap((line, index) => (picked(line) ? [index] : []));
    const complete = this.complete();
    if (rows.length === 0) {
      this.linesError.set('Chọn ít nhất một lần giao hàng.');
      return;
    }
    if (!complete) {
      return;
    }
    this.sent = rows;
    this.emit(this.form.getRawValue(), {
      kind: 'GOODS',
      incomeLines: null,
      lines: rows.map((row) => {
        const { deliveryLineId, quantity } = this.lines.at(row).getRawValue();
        return { deliveryLineId, quantity: quantity ?? '' };
      }),
    });
  }

  protected override fieldOf(field: string): string {
    return field.replace(/^lines\[(\d+)\]/, (whole, index: string) => {
      const row = this.sent.find((_row, position) => String(position) === index);
      return row === undefined ? whole : `lines[${String(row)}]`;
    });
  }

  private load(customer: string) {
    return openDeliveries(this.api, customer).pipe(
      catchError(() => {
        this.loading.set(false);
        this.failed.set(true);
        return EMPTY;
      }),
    );
  }

  /** Khách hàng chỉ có hàng ở một đơn vị thì điền sẵn đơn vị đó. */
  private pickOnlyUnit(): void {
    const [only, another] = new Set(this.deliveries()?.map((line) => line.orgUnitId));
    if (this.form.controls.orgUnitId.value === null && only !== undefined && another === undefined) {
      this.form.controls.orgUnitId.setValue(only);
    }
  }

  /** Dựng lại các dòng theo khách hàng và đơn vị đang chọn. Lập mới thì tích sẵn hết; sửa thì tích đúng các dòng đã lưu. */
  private showRows(): void {
    const { customerId, orgUnitId } = this.form.getRawValue();
    const all = this.deliveries();
    const mine = all?.filter((line) => line.orgUnitId === orgUnitId) ?? [];
    const saved = savedLines(this.invoice(), customerId, orgUnitId);
    const { salesOrderId } = this.start();
    this.lines.clear();
    if (all !== null) {
      for (const delivery of mine) {
        const line = saved?.get(delivery.id);
        const on =
          saved === null ? salesOrderId === null || delivery.salesOrderId === salesOrderId : line !== undefined;
        this.lines.push(this.line(delivery, on, line));
      }
      const open = new Set(mine.map(({ id }) => id));
      for (const line of saved?.values() ?? []) {
        if (!open.has(line.deliveryLineId)) {
          this.lines.push(this.line(null, true, line));
        }
      }
    }
    this.rowCount.set(this.lines.length);
    this.hint.set(all === null ? null : this.hintOf(all, mine.length, orgUnitId));
    this.follow();
  }

  private hintOf(all: readonly DeliveryLineView[], shown: number, orgUnitId: string | null): string | null {
    if (all.length === 0) {
      return 'Khách hàng này không còn hàng nào chờ hóa đơn.';
    }
    if (orgUnitId === null) {
      return 'Khách hàng này mua hàng ở nhiều đơn vị. Chọn đơn vị để thấy các lần giao.';
    }
    if (shown < all.length) {
      return `Còn ${String(all.length - shown)} dòng hàng bán ở đơn vị khác: lập hóa đơn riêng cho đơn vị đó.`;
    }
    return this.totalDeliveries() > all.length
      ? `Hiện ${String(all.length)} dòng giao sớm nhất trong ${String(this.totalDeliveries())} dòng. Lập xong hóa đơn này rồi lập tiếp.`
      : null;
  }

  private line(delivery: DeliveryLineView | null, on: boolean, saved?: SalesInvoiceLineView): LineForm {
    const line: LineForm = new FormGroup({
      picked: new FormControl(on, { nonNullable: true }),
      deliveryLineId: fixed(delivery?.id ?? saved?.deliveryLineId),
      deliveredOn: fixed(delivery?.deliveredOn ?? saved?.deliveredOn),
      salesOrderId: fixed(delivery?.salesOrderId ?? saved?.salesOrderId),
      itemId: fixed(delivery?.itemId ?? saved?.itemId),
      unitPrice: fixed(delivery?.unitPrice ?? saved?.unitPrice),
      quantity: new FormControl(saved?.quantity ?? delivery?.remainingQuantity ?? null, [
        Validators.required,
        decimalRange('0.0001', MAX_NUMBER),
      ]),
    });
    const { picked: check, quantity } = line.controls;
    // Dòng không chọn thì ô số lượng không tham gia kiểm tra.
    const sync = (chosen: boolean) =>
      chosen ? quantity.enable({ emitEvent: false }) : quantity.disable({ emitEvent: false });
    sync(on);
    check.valueChanges.subscribe(sync);
    return line;
  }

  private follow(): void {
    this.total.set(totalAmount(this.lines.controls.filter(picked).map((line) => line.getRawValue())));
  }

  private quantityNote(line: LineForm): string | null {
    const { deliveryLineId, quantity } = line.getRawValue();
    const delivery = this.deliveries()?.find(({ id }) => id === deliveryLineId);
    if (delivery === undefined) {
      return 'Lần giao này đã lên hóa đơn khác, hãy bỏ chọn.';
    }
    return quantity !== null && compare(quantity, delivery.remainingQuantity) !== 0
      ? `Chưa có hóa đơn: ${formatQuantity(delivery.remainingQuantity)}`
      : null;
  }
}

const fixed = (value: string | undefined) => new FormControl(value ?? '', { nonNullable: true });

/** Dòng của bản nháp đang sửa, khi vẫn giữ khách hàng và đơn vị của nó; `null` là coi như lập mới. */
function savedLines(
  invoice: SalesInvoiceView | null,
  customerId: string | null,
  orgUnitId: string | null,
): Map<string, SalesInvoiceLineView> | null {
  return invoice === null || invoice.customerId !== customerId || invoice.orgUnitId !== orgUnitId
    ? null
    : new Map(invoice.lines.map((line) => [line.deliveryLineId, line]));
}
