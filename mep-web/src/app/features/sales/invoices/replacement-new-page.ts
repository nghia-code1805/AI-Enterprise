import { ChangeDetectionStrategy, Component, computed, inject, input, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import type { SalesInvoiceReplacementRequest } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepDocumentLink, MepPageHeader, MepRef } from '@ui';
import { einvoiceNumber } from '../common/einvoice';
import { InvoiceStore } from './invoice.store';
import { ReplacementForm } from './replacement-form';
import { replacedInvoice } from './replacement-source';

/** Lập hóa đơn thay thế từ trang của hóa đơn đang sai. */
@Component({
  selector: 'mep-replacement-new-page',
  imports: [MepDocumentLink, MepPageHeader, MepRef, ReplacementForm],
  providers: [InvoiceStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Lập hóa đơn thay thế" [backLink]="'/sales/invoices/' + id()" backLabel="Hóa đơn cũ" />
    @if (source.data(); as loaded) {
      <dl class="mep-facts">
        <div>
          <dt>Hóa đơn cũ</dt>
          <dd><mep-document-link type="SALES_INVOICE" [id]="loaded.old.id" /> ({{ paperNo() }})</dd>
        </div>
        <div>
          <dt>Khách hàng</dt>
          <dd><mep-ref kind="CUSTOMER" [id]="loaded.old.customerId" /></dd>
        </div>
      </dl>
      <mep-replacement-form
        [old]="loaded.old"
        [customer]="loaded.customer"
        [busy]="store.saving()"
        [error]="store.error()"
        (submitted)="save($event)"
        (cancelled)="leave()"
      />
    } @else if (source.failed()) {
      <p class="mep-note" role="alert">
        Chưa tải được hóa đơn cũ.
        <button type="button" class="mep-link-button" (click)="source.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải hóa đơn…</p>
    }
  `,
})
export class ReplacementNewPage implements TracksUnsavedChanges {
  /** Id hóa đơn cũ, từ đường dẫn. */
  readonly id = input.required<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(InvoiceStore);
  private readonly form = viewChild(ReplacementForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected readonly source = replacedInvoice(this.id);
  protected readonly paperNo = computed(() => {
    const loaded = this.source.data();
    return loaded === null ? '' : einvoiceNumber(loaded.old);
  });

  protected save(replacement: SalesInvoiceReplacementRequest): void {
    this.store.create({ replacement, replaces: this.id() }, ({ body: { id } }) => {
      this.form()?.markSaved();
      this.notifier.info({ title: 'Đã lưu nháp', detail: 'Xem lại chỗ sửa rồi gửi duyệt.' });
      void this.router.navigate(['/sales/invoices', id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigate(['/sales/invoices', this.id()]);
  }
}
