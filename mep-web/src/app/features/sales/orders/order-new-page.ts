import { ChangeDetectionStrategy, Component, inject, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import type { SalesOrderWriteRequest } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader } from '@ui';
import { OrderForm } from './order-form';
import { OrderStore } from './order.store';

/** Lập đơn bán. Lưu xong là bản nháp; gửi duyệt ở trang của đơn, sau khi xem lại thuế và tổng tiền lõi tính. */
@Component({
  selector: 'mep-order-new-page',
  imports: [MepPageHeader, OrderForm],
  providers: [OrderStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Lập đơn bán" backLink="/sales/orders" backLabel="Đơn bán" />
    <mep-order-form [busy]="store.saving()" [error]="store.error()" (submitted)="save($event)" (cancelled)="leave()" />
  `,
})
export class OrderNewPage implements TracksUnsavedChanges {
  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(OrderStore);
  private readonly form = viewChild.required(OrderForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected save(value: SalesOrderWriteRequest): void {
    this.store.create(value, ({ body }) => {
      this.form().markSaved();
      this.notifier.info({ title: 'Đã lưu nháp', detail: 'Xem lại thuế và tổng tiền rồi gửi duyệt.' });
      // Thay địa chỉ: bấm Lùi từ trang của đơn thì về danh sách, không về form trống.
      void this.router.navigate(['/sales/orders', body.id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigate(['/sales/orders']);
  }
}
