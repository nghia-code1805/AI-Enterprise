import { ChangeDetectionStrategy, Component, computed, inject, input, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import type { SalesInvoiceWriteRequest } from '@api/generated';
import { isUuid } from '@core/documents';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader, MepTabs } from '@ui';
import { INVOICE_KIND } from '../common/names';
import type { InvoiceStart } from './invoice-entry';
import { InvoiceForm } from './invoice-form';
import { InvoiceStore, isInvoiceKind } from './invoice.store';

const TABS = Object.entries(INVOICE_KIND).map(([key, label]) => ({ key, label }));

const idOf = (value: string | undefined): string | null => (isUuid(value) ? value : null);

/** Lập hóa đơn bán: từ danh sách chờ hóa đơn, từ trang đơn bán, hoặc tự chọn khách hàng. */
@Component({
  selector: 'mep-sales-invoice-new-page',
  imports: [InvoiceForm, MepPageHeader, MepTabs],
  providers: [InvoiceStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Lập hóa đơn bán" backLink="/sales/invoices" backLabel="Hóa đơn bán" />
    <mep-tabs label="Loại hóa đơn" [tabs]="tabs" [active]="shownKind()" (activeChange)="choose($event)" />
    <section role="tabpanel" [id]="'panel-' + shownKind()" [attr.aria-labelledby]="'tab-' + shownKind()">
      <mep-sales-invoice-form
        [kind]="shownKind()"
        [start]="start()"
        [busy]="store.saving()"
        [error]="store.error()"
        (submitted)="save($event)"
        (cancelled)="leave()"
      />
    </section>
  `,
})
export class InvoiceNewPage implements TracksUnsavedChanges {
  /** Bốn giá trị từ địa chỉ trang. */
  readonly kind = input<string>();
  readonly customerId = input<string>();
  readonly orgUnitId = input<string>();
  readonly salesOrderId = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(InvoiceStore);
  private readonly form = viewChild(InvoiceForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected readonly tabs = TABS;
  protected readonly shownKind = computed(() => {
    const kind = this.kind();
    return isInvoiceKind(kind) ? kind : 'GOODS';
  });
  protected readonly start = computed<InvoiceStart>(() => ({
    customerId: idOf(this.customerId()),
    orgUnitId: idOf(this.orgUnitId()),
    salesOrderId: idOf(this.salesOrderId()),
  }));

  protected async choose(kind: string): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      void this.router.navigate([], { queryParams: { kind }, queryParamsHandling: 'merge', replaceUrl: true });
    }
  }

  protected save(content: SalesInvoiceWriteRequest): void {
    this.store.create({ content }, ({ body: { id } }) => {
      this.form()?.markSaved();
      this.notifier.info({ title: 'Đã lưu nháp', detail: 'Xem lại tiền và thuế rồi gửi duyệt.' });
      void this.router.navigate(['/sales/invoices', id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    const order = this.start().salesOrderId;
    void this.router.navigate(order === null ? ['/sales/invoices'] : ['/sales/orders', order]);
  }
}
