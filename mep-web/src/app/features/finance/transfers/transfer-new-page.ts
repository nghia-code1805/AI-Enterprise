import { ChangeDetectionStrategy, Component, inject, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import type { TransferOrderCreateRequest } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader } from '@ui';
import { CashAccounts } from '../common/cash-accounts';
import { TransferForm } from './transfer-form';
import { TransferOrderStore } from './transfer-order.store';

/** Lập lệnh chuyển tiền. */
@Component({
  selector: 'mep-transfer-new-page',
  imports: [MepPageHeader, TransferForm],
  providers: [TransferOrderStore, CashAccounts, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Lập lệnh chuyển tiền" backLink="/finance/transfer-orders" backLabel="Lệnh chuyển tiền" />
    <mep-transfer-form
      [busy]="store.saving()"
      [error]="store.error()"
      (submitted)="save($event)"
      (cancelled)="leave()"
    />
  `,
})
export class TransferNewPage implements TracksUnsavedChanges {
  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(TransferOrderStore);
  private readonly form = viewChild.required(TransferForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected save(body: TransferOrderCreateRequest): void {
    this.store.create(body, ({ body: { id } }) => {
      this.form().markSaved();
      this.notifier.info({ title: 'Đã lập lệnh', detail: 'Kiểm tra lại rồi xuất tệp để nạp lên ngân hàng.' });
      void this.router.navigate(['/finance/transfer-orders', id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigate(['/finance/transfer-orders']);
  }
}
