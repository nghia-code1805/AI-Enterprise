import { ChangeDetectionStrategy, Component, computed, inject, input, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { ApiClient } from '@api/api-client';
import type { SupplierCreditNoteWriteRequest, SupplierInvoiceSummaryView } from '@api/generated';
import { isUuid } from '@core/documents';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { relatedData } from '@core/state';
import { formatViDate } from '@shared/format';
import { Lookups, LookupChoice } from '@shared/lookups';
import { Notifier } from '@shared/notify/notifier';
import { MepDate, MepField, MepLookup, MepPageHeader, MepRef } from '@ui';
import { catchError, distinctUntilChanged, filter, map, Observable, of, switchMap } from 'rxjs';
import { paperNumber } from '../common/names';
import { CreditNoteForm } from './credit-note-form';
import { CreditedInvoice, creditableInvoices, creditedInvoice, CreditNoteStore } from './credit-note.store';

const choiceOf = (row: SupplierInvoiceSummaryView): LookupChoice => ({
  id: row.id,
  label: row.docNo ?? paperNumber(row),
  description: `Hóa đơn ${paperNumber(row)}, ngày ${formatViDate(row.invoiceDate)}`,
});

/** Lập giảm công nợ: từ trang hóa đơn, từ trang đơn mua, hoặc tự chọn hóa đơn. */
@Component({
  selector: 'mep-credit-note-new-page',
  imports: [CreditNoteForm, MepDate, MepField, MepLookup, MepPageHeader, MepRef, ReactiveFormsModule],
  providers: [CreditNoteStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header
      title="Lập giảm công nợ nhà cung cấp"
      backLink="/purchasing/credit-notes"
      backLabel="Giảm công nợ nhà cung cấp"
    />
    @if (chosenId() === null) {
      <div class="mep-form-grid">
        <mep-field
          label="Hóa đơn mua được giảm"
          required
          [control]="invoice"
          hint="Chỉ hóa đơn hàng hóa đã ghi sổ và chưa bị đảo"
        >
          <mep-lookup [formControl]="invoice" placeholder="Gõ số chứng từ hoặc số hóa đơn" [search]="search" />
        </mep-field>
      </div>
      @if (offered().length > 0) {
        <p>Hóa đơn của đơn mua này:</p>
        <ul class="mep-row-list">
          @for (choice of offered(); track choice.id) {
            <li>
              <button type="button" class="mep-link-button" (click)="invoice.setValue(choice.id)">
                {{ choice.label }}
              </button>
              <span>{{ choice.description }}</span>
            </li>
          }
        </ul>
      }
    } @else if (source.failed()) {
      <p class="mep-note" role="alert">
        Chưa tải được hóa đơn gốc.
        <button type="button" class="mep-link-button" (click)="source.reload()">Thử lại</button>
      </p>
    } @else {
      @if (source.data(); as loaded) {
        <dl class="mep-facts">
          <div>
            <dt>Hóa đơn được giảm</dt>
            <dd>
              {{ loaded.invoice.docNo }}: {{ paperNo() }}, ngày
              <mep-date [value]="loaded.invoice.invoiceDate" />
            </dd>
          </div>
          <div>
            <dt>Nhà cung cấp</dt>
            <dd><mep-ref kind="SUPPLIER" [id]="loaded.invoice.supplierId" /></dd>
          </div>
        </dl>
        <mep-credit-note-form
          [source]="loaded"
          [busy]="store.saving()"
          [error]="store.error()"
          (submitted)="save($event)"
          (cancelled)="leave()"
        />
      } @else {
        <p role="status">Đang tải hóa đơn…</p>
      }
    }
  `,
  styles: `
    .mep-facts {
      margin-bottom: 1.25rem;
    }
  `,
})
export class CreditNoteNewPage implements TracksUnsavedChanges {
  /** Từ `?supplierInvoiceId=`. */
  readonly supplierInvoiceId = input<string>();
  /** Từ `?purchaseOrderId=`: đơn chỉ có một hóa đơn thì chọn luôn hóa đơn đó. */
  readonly purchaseOrderId = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(CreditNoteStore);
  protected readonly lookups = inject(Lookups);
  private readonly form = viewChild(CreditNoteForm);
  private readonly api = inject(ApiClient);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected readonly invoice = new FormControl<string | null>(null);
  private readonly picked = signal<string | null>(null);
  protected readonly offered = signal<readonly LookupChoice[]>([]);
  protected readonly chosenId = computed(() => {
    const id = this.supplierInvoiceId();
    return this.picked() ?? (isUuid(id) ? id : null);
  });
  private readonly record = computed(() => {
    const id = this.chosenId();
    return id === null ? null : { id };
  });
  protected readonly source = relatedData<{ id: string }, CreditedInvoice | null>(this.record, [], null, ({ id }) =>
    creditedInvoice(this.api, id),
  );
  protected readonly paperNo = computed(() => {
    const loaded = this.source.data();
    return loaded === null ? '' : paperNumber(loaded.invoice);
  });

  protected readonly search = (q: string): Observable<LookupChoice[]> =>
    creditableInvoices(this.api, { q }).pipe(map((rows) => rows.map(choiceOf)));

  constructor() {
    this.invoice.valueChanges.pipe(takeUntilDestroyed()).subscribe((id) => this.picked.set(id));
    toObservable(this.purchaseOrderId)
      .pipe(
        filter(isUuid),
        distinctUntilChanged(),
        // Lỗi thì người dùng vẫn tự tìm được hóa đơn.
        switchMap((purchaseOrderId) =>
          creditableInvoices(this.api, { purchaseOrderId }).pipe(catchError(() => of([]))),
        ),
        takeUntilDestroyed(),
      )
      .subscribe((rows) => {
        const [only, another] = rows;
        if (only !== undefined && another === undefined && this.chosenId() === null) {
          this.picked.set(only.id);
        }
        this.offered.set(rows.map(choiceOf));
      });
  }

  protected save(body: SupplierCreditNoteWriteRequest): void {
    this.store.create(body, ({ body: { id } }) => {
      this.form()?.markSaved();
      this.notifier.info({ title: 'Đã lưu nháp', detail: 'So tổng tiền với hóa đơn điều chỉnh rồi gửi duyệt.' });
      void this.router.navigate(['/purchasing/credit-notes', id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    const id = this.supplierInvoiceId();
    void this.router.navigate(isUuid(id) ? ['/purchasing/invoices', id] : ['/purchasing/credit-notes']);
  }
}
