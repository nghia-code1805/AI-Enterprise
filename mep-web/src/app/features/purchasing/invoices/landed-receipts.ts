import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { ApiClient, OperationData } from '@api/api-client';
import type { PageResultPurchaseOrderSummaryView } from '@api/generated';
import { compare, subtract } from '@shared/decimal/decimal';
import type { LookupChoice } from '@shared/lookups';
import { MepDate, MepField, MepFieldError, MepLookup, MepQuantity, MepRef, MepSelect } from '@ui';
import { catchError, filter, map, Observable, of, switchMap } from 'rxjs';
import { ANY_DATE } from '../common/queries';
import { receiptLines } from '../common/receipt-lines';

/** Một lần nhận gánh chi phí mua hàng. `kept` là số còn giữ (đã nhận trừ đã trả); trống khi đọc lại từ bản đã lưu. */
export interface LandedReceipt {
  receiptLineId: string;
  purchaseOrderId: string;
  receivedOn: string;
  itemId: string;
  kept: string | null;
}

const BASIS = [
  { value: 'VALUE', label: 'Theo giá trị hàng' },
  { value: 'QUANTITY', label: 'Theo số lượng' },
];

/** Chọn các lần nhận hàng gánh một dòng chi phí mua hàng: thêm cả đơn mua, rồi bỏ lần nhận không liên quan. */
@Component({
  selector: 'mep-landed-receipts',
  imports: [ReactiveFormsModule, MepDate, MepField, MepFieldError, MepLookup, MepQuantity, MepRef, MepSelect],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <fieldset>
      <legend>Chia cho các lần nhận hàng</legend>
      <div class="mep-form-grid">
        <mep-field label="Cách chia" required [control]="basis()">
          <mep-select [formControl]="basis()" [options]="bases" />
        </mep-field>
        <mep-field
          label="Thêm hàng đã nhận của đơn mua"
          [control]="order"
          hint="Thêm hết hàng của đơn, rồi bỏ dòng không liên quan"
        >
          <mep-lookup [formControl]="order" placeholder="Gõ số đơn mua, ví dụ 000012" [search]="searchOrders" />
        </mep-field>
      </div>
      @if (note(); as text) {
        <p class="mep-form-hint" role="status">{{ text }}</p>
      }
      <ul class="mep-row-list">
        @for (item of receipts(); track item.receiptLineId) {
          <li>
            <mep-ref kind="ITEM" [id]="item.itemId" />
            <span
              >nhận <mep-date [value]="item.receivedOn" />,
              <mep-ref kind="DOCUMENT" [id]="item.purchaseOrderId" show="code" />
            </span>
            @if (item.kept !== null) {
              <span class="mep-landed-kept">còn giữ <mep-quantity [value]="item.kept" /></span>
            }
            <button type="button" class="mep-link-button" (click)="remove(item)">Bỏ</button>
          </li>
        }
      </ul>
      <mep-field-error [control]="control()" />
    </fieldset>
  `,
  styles: `
    fieldset {
      margin: 1rem 0 0;
      padding: 0.75rem 1rem;
      border: 1px solid var(--p-content-border-color, #e2e8f0);
      border-radius: 0.375rem;
    }
    .mep-landed-kept {
      display: inline-flex;
      gap: 0.25rem;
    }
  `,
})
export class LandedReceipts {
  readonly control = input.required<FormControl<readonly LandedReceipt[]>>();
  readonly basis = input.required<FormControl<string | null>>();
  /** Đơn vị của hóa đơn: chi phí chỉ chia được cho hàng nhận ở kho của đơn vị này. */
  readonly orgUnitId = input.required<string | null>();

  private readonly api = inject(ApiClient);
  private readonly tick = signal(0);

  protected readonly bases = BASIS;
  protected readonly order = new FormControl<string | null>(null);
  protected readonly note = signal<string | null>(null);
  protected readonly receipts = computed(() => {
    this.tick();
    return this.control().value;
  });

  protected readonly searchOrders = (q: string): Observable<LookupChoice[]> =>
    this.api
      .get<OperationData, { 200: PageResultPurchaseOrderSummaryView }>({
        url: '/api/purchase-orders',
        query: { ...ANY_DATE, q, status: 'APPROVED', sort: 'docDate,desc', page: 0, size: 20 },
      })
      .pipe(
        map(({ items }) =>
          items.map(({ id, docNo, description }) => ({ id, label: docNo ?? 'Chưa có số', description })),
        ),
      );

  constructor() {
    effect((onCleanup) => {
      const events = this.control().events.subscribe(() => this.tick.update((value) => value + 1));
      onCleanup(() => events.unsubscribe());
    });
    this.order.valueChanges
      .pipe(
        filter((id) => id !== null),
        switchMap((purchaseOrderId) =>
          receiptLines(this.api, { purchaseOrderId }).pipe(
            map(({ lines }) => lines),
            catchError(() => of(null)),
          ),
        ),
        takeUntilDestroyed(),
      )
      .subscribe((lines) => {
        untracked(() => this.order.reset(null, { emitEvent: false }));
        if (lines === null) {
          this.note.set('Chưa tải được các lần nhận của đơn mua. Hãy chọn lại đơn.');
          return;
        }
        const known = new Set(this.control().value.map(({ receiptLineId }) => receiptLineId));
        const added = lines
          .map((line) => ({ line, kept: subtract(line.baseQuantity, line.returnedQuantity) }))
          .filter(({ line, kept }) => line.orgUnitId === this.orgUnitId() && compare(kept, '0') > 0)
          .filter(({ line }) => !known.has(line.id))
          .map(({ line: { id, purchaseOrderId, receivedOn, itemId }, kept }) => ({
            receiptLineId: id,
            purchaseOrderId,
            receivedOn,
            itemId,
            kept,
          }));
        this.note.set(added.length === 0 ? 'Đơn này không có thêm hàng đã nhận ở đơn vị của hóa đơn.' : null);
        this.change([...this.control().value, ...added]);
      });
  }

  protected remove(item: LandedReceipt): void {
    this.change(this.control().value.filter(({ receiptLineId }) => receiptLineId !== item.receiptLineId));
  }

  private change(next: readonly LandedReceipt[]): void {
    this.control().setValue(next);
    this.control().markAsDirty();
  }
}
