import { ChangeDetectionStrategy, Component, inject, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader } from '@ui';
import { CustomerForm, CustomerFormValue } from './customer-form';
import { CustomerStore } from './customer.store';

/** Thêm khách hàng. Lưu xong là đã vào hàng chờ duyệt; người khác duyệt thì mới dùng được. */
@Component({
  selector: 'mep-customer-new-page',
  imports: [CustomerForm, MepPageHeader],
  providers: [CustomerStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Thêm khách hàng" backLink="/masterdata/customers" backLabel="Khách hàng">
      <p class="mep-note">Lưu xong, khách hàng ở trạng thái “Chờ duyệt” cho tới khi một người khác duyệt.</p>
    </mep-page-header>
    <mep-customer-form
      [busy]="store.saving()"
      [error]="store.error()"
      (submitted)="save($event)"
      (cancelled)="leave()"
    />
  `,
})
export class CustomerNewPage implements TracksUnsavedChanges {
  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(CustomerStore);
  private readonly form = viewChild.required(CustomerForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected save(value: CustomerFormValue): void {
    this.store.create(value, ({ body }) => {
      this.form().markSaved();
      this.notifier.info({ title: 'Đã lưu khách hàng', detail: `${body.code} đang chờ duyệt.` });
      // Thay địa chỉ: bấm Lùi từ trang chi tiết thì về danh sách, không về form trống.
      void this.router.navigate(['/masterdata/customers', body.id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigate(['/masterdata/customers']);
  }
}
