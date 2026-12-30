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
import { RequisitionStore } from '../requisitions/requisition.store';
import { OrderForm } from './order-form';
import { NewOrder, OrderStore } from './order.store';

/** Lập đơn mua: từ trống, hoặc từ đề nghị mua nêu ở `?requisitionId=`. */
@Component({
  selector: 'mep-purchase-order-new-page',
  imports: [MepPageHeader, OrderForm],
  providers: [OrderStore, RequisitionStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header [title]="title()" backLink="/purchasing/orders" backLabel="Đơn mua" />
    @if (!fromRequisition() || requisitions.doc() !== null) {
      <mep-purchase-order-form
        [requisition]="fromRequisition() ? requisitions.doc() : null"
        [busy]="store.saving()"
        [error]="store.error()"
        (submitted)="save({ manual: $event })"
        (submittedFrom)="save({ requisition: $event })"
        (cancelled)="leave()"
      />
    } @else if (requisitions.error(); as error) {
      <p role="alert">
        Không mở được đề nghị mua. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="requisitions.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải đề nghị mua…</p>
    }
  `,
})
export class OrderNewPage implements TracksUnsavedChanges {
  /** Từ `?requisitionId=`. */
  readonly requisitionId = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(OrderStore);
  protected readonly requisitions = inject(RequisitionStore);
  private readonly form = viewChild(OrderForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected readonly fromRequisition = computed(() => isUuid(this.requisitionId()));
  protected readonly title = computed(() => {
    const requisition = this.fromRequisition() ? this.requisitions.doc() : null;
    return requisition === null ? 'Lập đơn mua' : `Lập đơn mua theo ${requisition.docNo ?? 'đề nghị mua'}`;
  });

  constructor() {
    effect(() => {
      const id = this.requisitionId();
      if (isUuid(id)) {
        untracked(() => this.requisitions.load(id));
      }
    });
  }

  protected save(order: NewOrder): void {
    this.store.create(order, ({ body }) => {
      this.form()?.markSaved();
      const priced = 'manual' in order;
      this.notifier.info({
        title: 'Đã lưu nháp',
        detail: priced ? 'Xem lại thuế và tổng tiền rồi gửi duyệt.' : 'Điền đơn giá từng dòng rồi lưu.',
      });
      void this.router.navigate(['/purchasing/orders', body.id], {
        replaceUrl: true,
        ...(priced ? {} : { queryParams: { edit: '1' } }),
      });
    });
  }

  protected leave(): void {
    void this.router.navigate(['/purchasing/orders']);
  }
}
