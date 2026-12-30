import { ChangeDetectionStrategy, Component, computed, inject, input, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import type { SupplierInvoiceWriteRequest } from '@api/generated';
import { isUuid } from '@core/documents';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader, MepTabs } from '@ui';
import { INVOICE_KIND } from '../common/names';
import type { InvoiceStart } from './invoice-entry';
import { InvoiceForm } from './invoice-form';
import { InvoiceStore, isInvoiceKind } from './invoice.store';

const TABS = Object.entries(INVOICE_KIND).map(([key, label]) => ({ key, label }));

/** Lập hóa đơn mua: chọn loại, hoặc mở từ danh sách chờ hóa đơn với nhà cung cấp và đơn vị có sẵn. */
@Component({
  selector: 'mep-invoice-new-page',
  imports: [InvoiceForm, MepPageHeader, MepTabs],
  providers: [InvoiceStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Lập hóa đơn mua" backLink="/purchasing/invoices" backLabel="Hóa đơn mua" />
    <mep-tabs label="Loại hóa đơn" [tabs]="tabs" [active]="shownKind()" (activeChange)="choose($event)" />
    <section role="tabpanel" [id]="'panel-' + shownKind()" [attr.aria-labelledby]="'tab-' + shownKind()">
      <mep-supplier-invoice-form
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
  /** Từ `?kind=`. */
  readonly kind = input<string>();
  /** Từ `?supplierId=`. */
  readonly supplierId = input<string>();
  /** Từ `?orgUnitId=`. */
  readonly orgUnitId = input<string>();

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
  protected readonly start = computed<InvoiceStart>(() => {
    const supplierId = this.supplierId();
    const orgUnitId = this.orgUnitId();
    return {
      supplierId: isUuid(supplierId) ? supplierId : null,
      orgUnitId: isUuid(orgUnitId) ? orgUnitId : null,
    };
  });

  protected async choose(kind: string): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      void this.router.navigate([], { queryParams: { kind }, queryParamsHandling: 'merge', replaceUrl: true });
    }
  }

  protected save(body: SupplierInvoiceWriteRequest): void {
    this.store.create(body, ({ body: { id } }) => {
      this.form()?.markSaved();
      this.notifier.info({ title: 'Đã lưu nháp', detail: 'So tổng tiền với hóa đơn giấy rồi gửi duyệt.' });
      void this.router.navigate(['/purchasing/invoices', id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigate(['/purchasing/invoices']);
  }
}
