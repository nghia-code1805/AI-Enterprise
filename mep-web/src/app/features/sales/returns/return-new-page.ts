import { ChangeDetectionStrategy, Component, computed, inject, input, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { ApiClient } from '@api/api-client';
import type { SalesInvoiceSummaryView, SalesReturnCreateRequest } from '@api/generated';
import { isUuid } from '@core/documents';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { relatedData } from '@core/state';
import { compare } from '@shared/decimal/decimal';
import { formatViDate } from '@shared/format';
import type { LookupChoice } from '@shared/lookups';
import { Notifier } from '@shared/notify/notifier';
import { MepDate, MepField, MepLookup, MepPageHeader, MepRef } from '@ui';
import { map, Observable } from 'rxjs';
import { einvoiceNumber } from '../common/einvoice';
import { ReturnForm } from './return-form';
import { returnableInvoices, ReturnSource, returnSource, ReturnStore } from './return.store';

const choiceOf = (row: SalesInvoiceSummaryView): LookupChoice => ({
  id: row.id,
  label: row.docNo ?? einvoiceNumber(row),
  description: `Hóa đơn ${einvoiceNumber(row)}, ngày ${formatViDate(row.einvoiceDate ?? row.docDate)}`,
});

/** Lập hàng trả lại, giảm giá: từ trang hóa đơn, hoặc tự chọn hóa đơn. */
@Component({
  selector: 'mep-return-new-page',
  imports: [MepDate, MepField, MepLookup, MepPageHeader, MepRef, ReactiveFormsModule, ReturnForm],
  providers: [ReturnStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Lập hàng trả lại, giảm giá" backLink="/sales/returns" backLabel="Hàng trả lại, giảm giá" />
    @if (chosenId() === null) {
      <div class="mep-form-grid">
        <mep-field
          label="Hóa đơn bán"
          required
          [control]="invoice"
          hint="Chỉ hóa đơn bán hàng đã phát hành và chưa bị thay thế"
        >
          <mep-lookup [formControl]="invoice" placeholder="Gõ số chứng từ hoặc số hóa đơn" [search]="search" />
        </mep-field>
      </div>
    } @else if (source.failed()) {
      <p class="mep-note" role="alert">
        Chưa tải được hóa đơn.
        <button type="button" class="mep-link-button" (click)="source.reload()">Thử lại</button>
      </p>
    } @else {
      @if (source.data(); as loaded) {
        <dl class="mep-facts">
          <div>
            <dt>Hóa đơn bán</dt>
            <dd>
              {{ loaded.invoice.docNo }}: {{ paperNo() }}, ngày <mep-date [value]="loaded.invoice.einvoiceDate" />
            </dd>
          </div>
          <div>
            <dt>Khách hàng</dt>
            <dd><mep-ref kind="CUSTOMER" [id]="loaded.invoice.customerId" /></dd>
          </div>
        </dl>
        @if (nothingLeft()) {
          <p class="mep-note">Hóa đơn này đã trả lại, giảm giá hết, không còn gì để lập.</p>
        } @else {
          <mep-return-form
            [source]="loaded"
            [busy]="store.saving()"
            [error]="store.error()"
            (submitted)="save($event)"
            (cancelled)="leave()"
          />
        }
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
export class ReturnNewPage implements TracksUnsavedChanges {
  /** Từ `?invoiceId=`. */
  readonly invoiceId = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(ReturnStore);
  private readonly form = viewChild(ReturnForm);
  private readonly api = inject(ApiClient);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected readonly invoice = new FormControl<string | null>(null);
  private readonly picked = signal<string | null>(null);
  protected readonly chosenId = computed(() => {
    const id = this.invoiceId();
    return this.picked() ?? (isUuid(id) ? id : null);
  });
  private readonly record = computed(() => {
    const id = this.chosenId();
    return id === null ? null : { id };
  });
  protected readonly source = relatedData<{ id: string }, ReturnSource | null>(this.record, [], null, ({ id }) =>
    returnSource(this.api, id),
  );
  protected readonly paperNo = computed(() => {
    const loaded = this.source.data();
    return loaded === null ? '' : einvoiceNumber(loaded.invoice);
  });
  protected readonly nothingLeft = computed(() =>
    [...(this.source.data()?.remaining.values() ?? [])].every(
      ({ remainingQuantity, remainingAmount }) =>
        compare(remainingQuantity, '0') === 0 && compare(remainingAmount, '0') === 0,
    ),
  );

  protected readonly search = (q: string): Observable<LookupChoice[]> =>
    returnableInvoices(this.api, q).pipe(map((rows) => rows.map(choiceOf)));

  constructor() {
    this.invoice.valueChanges.pipe(takeUntilDestroyed()).subscribe((id) => this.picked.set(id));
  }

  protected save(body: SalesReturnCreateRequest): void {
    this.store.create(body, ({ body: { id } }) => {
      this.form()?.markSaved();
      this.notifier.info({ title: 'Đã lưu nháp', detail: 'Xem lại số tiền rồi gửi duyệt.' });
      void this.router.navigate(['/sales/returns', id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    const id = this.invoiceId();
    void this.router.navigate(isUuid(id) ? ['/sales/invoices', id] : ['/sales/returns']);
  }
}
