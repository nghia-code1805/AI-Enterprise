import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  untracked,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import { isUuid } from '@core/documents';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader } from '@ui';
import { QuotationStore } from '../quotations/quotation.store';
import { OrderForm } from './order-form';
import { OrderFromQuotationForm } from './order-from-quotation-form';
import { NewOrder, OrderStore } from './order.store';

/**
 * Lập đơn bán: từ trống, hoặc từ báo giá nêu ở `?quotationId=`. Lưu xong là bản nháp; gửi duyệt ở trang của đơn, sau khi xem lại thuế và
 * tổng tiền lõi tính.
 */
@Component({
  selector: 'mep-order-new-page',
  imports: [MepPageHeader, OrderForm, OrderFromQuotationForm],
  providers: [OrderStore, QuotationStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header [title]="title()" backLink="/sales/orders" backLabel="Đơn bán" />
    @if (!fromQuotation()) {
      <mep-order-form
        [busy]="store.saving()"
        [error]="store.error()"
        (submitted)="save({ manual: $event })"
        (cancelled)="leave()"
      />
    } @else if (quotations.doc(); as quotation) {
      <mep-order-from-quotation-form
        [quotation]="quotation"
        [busy]="store.saving()"
        [error]="store.error()"
        (submitted)="save({ quotation: $event })"
        (cancelled)="leave()"
      />
    } @else if (quotations.error(); as error) {
      <p role="alert">
        Không mở được báo giá. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="quotations.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải báo giá…</p>
    }
  `,
})
export class OrderNewPage implements TracksUnsavedChanges {
  /** Từ `?quotationId=`. */
  readonly quotationId = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(OrderStore);
  protected readonly quotations = inject(QuotationStore);
  private readonly manual = viewChild(OrderForm);
  private readonly copied = viewChild(OrderFromQuotationForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected readonly fromQuotation = computed(() => isUuid(this.quotationId()));
  protected readonly title = computed(() => {
    const quotation = this.fromQuotation() ? this.quotations.doc() : null;
    return quotation === null ? 'Lập đơn bán' : `Lập đơn bán theo ${quotation.docNo ?? 'báo giá'}`;
  });

  constructor() {
    effect(() => {
      const id = this.quotationId();
      if (isUuid(id)) {
        untracked(() => this.quotations.load(id));
      }
    });
  }

  protected save(order: NewOrder): void {
    this.store.create(order, ({ body }) => {
      this.manual()?.markSaved();
      this.copied()?.markSaved();
      this.notifier.info({ title: 'Đã lưu nháp', detail: 'Xem lại thuế và tổng tiền rồi gửi duyệt.' });
      // Thay địa chỉ: bấm Lùi từ trang của đơn thì về danh sách, không về form trống.
      void this.router.navigate(['/sales/orders', body.id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    const id = this.quotationId();
    void this.router.navigate(isUuid(id) ? ['/sales/quotations', id] : ['/sales/orders']);
  }
}
