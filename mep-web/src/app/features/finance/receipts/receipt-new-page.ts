import { ChangeDetectionStrategy, Component, computed, inject, input, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import type { ReceiptWriteRequest } from '@api/generated';
import { isUuid } from '@core/documents';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { isIsoDate } from '@shared/dates';
import { isValidDecimal } from '@shared/decimal/decimal';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader, MepTabs } from '@ui';
import { CashAccounts } from '../common/cash-accounts';
import { isReceiptKind, RECEIPT_KIND } from '../common/names';
import { ReceiptForm, ReceiptStart } from './receipt-form';
import { ReceiptStore } from './receipt.store';
import { SalaryReturnForm } from './salary-return-form';

const TABS = Object.entries(RECEIPT_KIND).map(([key, label]) => ({ key, label }));

/** Lập phiếu thu: chọn loại, hoặc mở từ một hóa đơn bán, một giao dịch trên sao kê với các ô đã điền sẵn. */
@Component({
  selector: 'mep-receipt-new-page',
  imports: [MepPageHeader, MepTabs, ReceiptForm, SalaryReturnForm],
  providers: [ReceiptStore, UnsavedChanges, CashAccounts],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Lập phiếu thu" backLink="/finance/receipts" backLabel="Phiếu thu" />
    <mep-tabs label="Loại phiếu thu" [tabs]="tabs" [active]="shownKind()" (activeChange)="choose($event)" />
    <section role="tabpanel" [id]="'panel-' + shownKind()" [attr.aria-labelledby]="'tab-' + shownKind()">
      @if (partnerKind(); as kind) {
        <mep-receipt-form
          [kind]="kind"
          [start]="start()"
          [busy]="store.saving()"
          [error]="store.error()"
          (submitted)="save($event)"
          (cancelled)="leave()"
        />
      } @else {
        <mep-salary-return-form
          [busy]="store.saving()"
          [error]="store.error()"
          (submitted)="save($event)"
          (cancelled)="leave()"
        />
      }
    </section>
  `,
})
export class ReceiptNewPage implements TracksUnsavedChanges {
  /** Từ `?kind=`. */
  readonly kind = input<string>();
  /** Từ `?customerId=` hoặc `?supplierId=`. */
  readonly customerId = input<string>();
  readonly supplierId = input<string>();
  /** Từ `?settleDocId=`: hóa đơn cần tích sẵn. */
  readonly settleDocId = input<string>();

  /** Từ một giao dịch tiền vào trên sao kê: quỹ, ngày, số tiền, số tham chiếu, nội dung. */
  readonly cashAccountId = input<string>();
  readonly docDate = input<string>();
  readonly amount = input<string>();
  readonly bankRef = input<string>();
  readonly description = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(ReceiptStore);
  private readonly partnerForm = viewChild(ReceiptForm);
  private readonly salaryForm = viewChild(SalaryReturnForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected readonly tabs = TABS;
  protected readonly shownKind = computed(() => {
    const kind = this.kind();
    return isReceiptKind(kind) ? kind : 'CUSTOMER';
  });
  protected readonly partnerKind = computed(() => {
    const kind = this.shownKind();
    return kind === 'SALARY_RETURN' ? null : kind;
  });
  protected readonly start = computed<ReceiptStart>(() => {
    const partnerId = this.shownKind() === 'CUSTOMER' ? this.customerId() : this.supplierId();
    const settleDocId = this.settleDocId();
    const cashAccountId = this.cashAccountId();
    const docDate = this.docDate();
    const amount = this.amount();
    return {
      partnerId: isUuid(partnerId) ? partnerId : null,
      settleDocId: isUuid(settleDocId) ? settleDocId : null,
      cashAccountId: isUuid(cashAccountId) ? cashAccountId : null,
      docDate: isIsoDate(docDate) ? docDate : null,
      amount: amount !== undefined && isValidDecimal(amount) ? amount : null,
      bankRef: this.bankRef()?.slice(0, 100) ?? null,
      description: this.description()?.slice(0, 1000) ?? null,
    };
  });

  protected async choose(kind: string): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      void this.router.navigate([], { queryParams: { kind }, queryParamsHandling: 'merge', replaceUrl: true });
    }
  }

  protected save(body: ReceiptWriteRequest): void {
    this.store.create(body, ({ body: { id } }) => {
      (this.partnerForm() ?? this.salaryForm())?.markSaved();
      this.notifier.info({ title: 'Đã lưu nháp', detail: 'Xem lại rồi gửi duyệt.' });
      void this.router.navigate(['/finance/receipts', id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigate(['/finance/receipts']);
  }
}
