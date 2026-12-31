import { ChangeDetectionStrategy, Component, computed, inject, input, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import type { JournalVoucherWriteRequest } from '@api/generated';
import { isUuid } from '@core/documents';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { isIsoDate } from '@shared/dates';
import { isValidDecimal } from '@shared/decimal/decimal';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader } from '@ui';
import { VoucherForm, VoucherStart } from './voucher-form';
import type { VoucherLineStart } from './voucher-lines';
import { isAccountCode, VoucherStore } from './voucher.store';

/** Lập phiếu kế toán, hoặc mở từ một dòng phí, lãi trên sao kê với dòng của tài khoản ngân hàng đã điền sẵn. */
@Component({
  selector: 'mep-voucher-new-page',
  imports: [MepPageHeader, VoucherForm],
  providers: [VoucherStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Lập phiếu kế toán" backLink="/accounting/journal-vouchers" backLabel="Phiếu kế toán" />
    <mep-voucher-form
      [start]="start()"
      [busy]="store.saving()"
      [error]="store.error()"
      (submitted)="save($event)"
      (cancelled)="leave()"
    />
  `,
})
export class VoucherNewPage implements TracksUnsavedChanges {
  /** Từ một giao dịch trên sao kê: đơn vị, ngày, nội dung, tài khoản sổ cái của quỹ, số tiền, và quỹ tăng (`IN`) hay giảm (`OUT`). */
  readonly orgUnitId = input<string>();
  readonly docDate = input<string>();
  readonly description = input<string>();
  readonly accountCode = input<string>();
  readonly amount = input<string>();
  readonly direction = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(VoucherStore);
  private readonly form = viewChild.required(VoucherForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected readonly start = computed<VoucherStart>(() => {
    const orgUnitId = this.orgUnitId();
    const docDate = this.docDate();
    return {
      orgUnitId: isUuid(orgUnitId) ? orgUnitId : null,
      docDate: isIsoDate(docDate) ? docDate : null,
      description: this.description()?.slice(0, 1000) ?? null,
      lines: this.knownLines(),
    };
  });

  protected save(body: JournalVoucherWriteRequest): void {
    this.store.create(body, ({ body: { id } }) => {
      this.form().markSaved();
      this.notifier.info({ title: 'Đã lưu nháp', detail: 'Xem lại rồi gửi duyệt.' });
      void this.router.navigate(['/accounting/journal-vouchers', id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigate(['/accounting/journal-vouchers']);
  }

  private knownLines(): VoucherLineStart[] {
    const accountCode = this.accountCode();
    const amount = this.amount();
    if (!isAccountCode(accountCode) || amount === undefined || !isValidDecimal(amount)) {
      return [];
    }
    return this.direction() === 'IN'
      ? [{ accountCode, debit: amount }, { credit: amount }]
      : [{ debit: amount }, { accountCode, credit: amount }];
  }
}
