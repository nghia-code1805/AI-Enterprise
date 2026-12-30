import { ChangeDetectionStrategy, Component, inject, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import type { QuotationWriteRequest } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader } from '@ui';
import { QuotationForm } from './quotation-form';
import { QuotationStore } from './quotation.store';

/** Lập báo giá. */
@Component({
  selector: 'mep-quotation-new-page',
  imports: [MepPageHeader, QuotationForm],
  providers: [QuotationStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Lập báo giá" backLink="/sales/quotations" backLabel="Báo giá" />
    <mep-quotation-form
      [busy]="store.saving()"
      [error]="store.error()"
      (submitted)="save($event)"
      (cancelled)="leave()"
    />
  `,
})
export class QuotationNewPage implements TracksUnsavedChanges {
  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(QuotationStore);
  private readonly form = viewChild.required(QuotationForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected save(value: QuotationWriteRequest): void {
    this.store.create(value, ({ body }) => {
      this.form().markSaved();
      this.notifier.info({ title: 'Đã lưu nháp', detail: 'Xem lại thuế và tổng tiền rồi gửi duyệt.' });
      void this.router.navigate(['/sales/quotations', body.id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigate(['/sales/quotations']);
  }
}
