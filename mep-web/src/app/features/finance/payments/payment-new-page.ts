import { ChangeDetectionStrategy, Component, computed, inject, input, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import type { PaymentWriteRequest } from '@api/generated';
import { isUuid } from '@core/documents';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader, MepTabs } from '@ui';
import { CashAccounts } from '../common/cash-accounts';
import { isPaymentKind, PAYMENT_KIND } from '../common/names';
import { PaymentEntry } from './payment-entry';
import type { PaymentStart } from './payment-form';
import { PaymentStore } from './payment.store';

const TABS = Object.entries(PAYMENT_KIND).map(([key, label]) => ({ key, label }));

/** Lập phiếu chi: chọn loại, hoặc mở từ một hóa đơn mua với nhà cung cấp và khoản nợ có sẵn. */
@Component({
  selector: 'mep-payment-new-page',
  imports: [MepPageHeader, MepTabs, PaymentEntry],
  providers: [PaymentStore, UnsavedChanges, CashAccounts],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Lập phiếu chi" backLink="/finance/payments" backLabel="Phiếu chi" />
    <mep-tabs label="Loại phiếu chi" [tabs]="tabs" [active]="shownKind()" (activeChange)="choose($event)" />
    <section role="tabpanel" [id]="'panel-' + shownKind()" [attr.aria-labelledby]="'tab-' + shownKind()">
      <mep-payment-entry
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
export class PaymentNewPage implements TracksUnsavedChanges {
  /** Từ `?kind=`. */
  readonly kind = input<string>();
  /** Từ `?supplierId=` hoặc `?customerId=`. */
  readonly supplierId = input<string>();
  readonly customerId = input<string>();
  /** Từ `?settleDocId=`: hóa đơn cần tích sẵn. */
  readonly settleDocId = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(PaymentStore);
  private readonly entry = viewChild(PaymentEntry);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected readonly tabs = TABS;
  protected readonly shownKind = computed(() => {
    const kind = this.kind();
    return isPaymentKind(kind) ? kind : 'SUPPLIER';
  });
  protected readonly start = computed<PaymentStart>(() => {
    const partnerId = this.shownKind() === 'SUPPLIER' ? this.supplierId() : this.customerId();
    const settleDocId = this.settleDocId();
    return {
      partnerId: isUuid(partnerId) ? partnerId : null,
      settleDocId: isUuid(settleDocId) ? settleDocId : null,
    };
  });

  protected async choose(kind: string): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      void this.router.navigate([], { queryParams: { kind }, queryParamsHandling: 'merge', replaceUrl: true });
    }
  }

  protected save(body: PaymentWriteRequest): void {
    this.store.create(body, ({ body: { id } }) => {
      this.entry()?.markSaved();
      this.notifier.info({ title: 'Đã lưu nháp', detail: 'Xem lại rồi gửi duyệt.' });
      void this.router.navigate(['/finance/payments', id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigate(['/finance/payments']);
  }
}
