import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import type { RfqCloseRequest } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { askThen } from '@shared/notify/ask-then';
import { Notifier } from '@shared/notify/notifier';
import { MepDate, MepPageHeader, MepProblemNote, MepRef, MepRelatedDocument, MepRelatedDocuments, MepTag } from '@ui';
import { RFQ_STATUS } from '../common/names';
import { RfqCloseForm } from './rfq-close-form';
import { RfqForm } from './rfq-form';
import { RfqPriceTable } from './rfq-price-table';
import { RfqQuoteForm } from './rfq-quote-form';
import { RfqChange, RfqStore } from './rfq.store';

/** Việc đang làm trên trang: sửa thông tin chung, ghi giá của một nơi, hoặc chọn nhà cung cấp. `null` là chỉ xem. */
type Task = 'header' | 'choose' | { supplierId: string } | null;

/** Trang của một yêu cầu báo giá: so sánh giá các nơi, ghi giá từng nơi, chọn nơi mua thì ra đơn mua nháp. */
@Component({
  selector: 'mep-rfq-page',
  imports: [
    MepDate,
    MepPageHeader,
    MepProblemNote,
    MepRef,
    MepRelatedDocuments,
    MepTag,
    RfqCloseForm,
    RfqForm,
    RfqPriceTable,
    RfqQuoteForm,
  ],
  providers: [RfqStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let rfq = store.doc();
    <mep-page-header
      backLink="/purchasing/rfqs"
      backLabel="Yêu cầu báo giá"
      [title]="rfq === null ? 'Yêu cầu báo giá' : 'Yêu cầu báo giá ' + rfq.code"
    >
      @if (rfq !== null) {
        <mep-tag status [label]="statuses[rfq.status].label" [tone]="statuses[rfq.status].tone" />
      }
      <ng-container actions>
        @if (task() === null) {
          @if (canChoose()) {
            <button type="button" class="mep-button" [disabled]="!store.idle()" (click)="open('choose')">
              Chọn nhà cung cấp
            </button>
          }
          @if (canUpdate()) {
            <button
              type="button"
              class="mep-button mep-button-secondary"
              [disabled]="!store.idle()"
              (click)="open('header')"
            >
              Sửa
            </button>
            <button type="button" class="mep-button mep-button-danger" [disabled]="!store.idle()" (click)="cancelRfq()">
              Hủy yêu cầu
            </button>
          }
        }
      </ng-container>
      <mep-problem-note [error]="store.error()" [shownFields]="shownFields" />
    </mep-page-header>
    @if (rfq !== null) {
      @if (rfq.cancelReason !== null) {
        <p class="mep-note">Yêu cầu đã hủy. Lý do: {{ rfq.cancelReason }}</p>
      }
      @if (orderRemoved()) {
        <p class="mep-note" data-testid="rfq-order-removed">
          Đơn mua lập từ yêu cầu này đã bị xóa. Có thể chọn lại nhà cung cấp để lập đơn khác.
        </p>
      }
      @if (task() === 'header') {
        <mep-rfq-form
          [rfq]="rfq"
          [busy]="store.saving()"
          [error]="store.error()"
          (changed)="save({ header: $event })"
          (cancelled)="leaveTask()"
        />
      } @else {
        <dl class="mep-facts">
          <div>
            <dt>Đơn vị</dt>
            <dd><mep-ref kind="ORG_UNIT" [id]="rfq.orgUnitId" /></dd>
          </div>
          <div>
            <dt>Hạn trả lời</dt>
            <dd>
              @if (rfq.responseDue !== null) {
                <mep-date [value]="rfq.responseDue" />
              } @else {
                —
              }
            </dd>
          </div>
          <div>
            <dt>Diễn giải</dt>
            <dd>{{ rfq.description }}</dd>
          </div>
        </dl>
        @if (quoting(); as supplierId) {
          <mep-rfq-quote-form
            [rfq]="rfq"
            [supplierId]="supplierId"
            [busy]="store.saving()"
            [error]="store.error()"
            (submitted)="save({ supplierId, quote: $event })"
            (cancelled)="leaveTask()"
          />
        } @else {
          @if (task() === 'choose') {
            <mep-rfq-close-form
              [rfq]="rfq"
              [busy]="store.transitioning()"
              [error]="store.error()"
              (submitted)="choose($event)"
              (cancelled)="leaveTask()"
            />
          }
          <h2>So sánh báo giá</h2>
          <mep-rfq-price-table [rfq]="rfq" [canQuote]="canQuote()" (quote)="open({ supplierId: $event })" />
          @if (!seesPrices()) {
            <p class="mep-form-hint">Bạn không có quyền xem giá mua.</p>
          }
          <mep-related-documents [documents]="related()" />
        }
      }
    } @else if (store.error()) {
      <p>
        Không mở được yêu cầu báo giá này.
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
})
export class RfqPage implements TracksUnsavedChanges {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(RfqStore);
  private readonly session = inject(SessionStore);
  private readonly notifier = inject(Notifier);
  private readonly router = inject(Router);
  private readonly headerForm = viewChild(RfqForm);
  private readonly quoteForm = viewChild(RfqQuoteForm);
  private readonly closeForm = viewChild(RfqCloseForm);

  protected readonly statuses = RFQ_STATUS;
  /** Lỗi ở các ô này đã hiện ngay tại ô. */
  protected readonly shownFields = ['description', 'responseDue', 'supplierId', 'warehouseId', 'docDate', 'note'];
  protected readonly task = signal<Task>(null);
  protected readonly quoting = computed(() => {
    const task = this.task();
    return typeof task === 'object' && task !== null ? task.supplierId : null;
  });
  private readonly may = computed(() => this.session.can('purchasing.rfq:update'));
  protected readonly seesPrices = computed(() => this.session.can('purchasing.price:read'));
  protected readonly canUpdate = computed(() => this.may() && this.store.doc()?.status === 'OPEN');
  /** Không thấy giá mà ghi thì xóa mất giá đã có. */
  protected readonly canQuote = computed(() => this.canUpdate() && this.seesPrices() && this.task() === null);
  protected readonly orderRemoved = computed(() => {
    const rfq = this.store.doc();
    return rfq?.status === 'CLOSED' && rfq.purchaseOrderId === null;
  });
  protected readonly canChoose = computed(
    () =>
      this.may() &&
      this.session.can('purchasing.order:create') &&
      (this.store.doc()?.status === 'OPEN' || this.orderRemoved()) &&
      (this.store.doc()?.suppliers.some(({ complete }) => complete) ?? false),
  );
  protected readonly related = computed<readonly MepRelatedDocument[]>(() => {
    const rfq = this.store.doc();
    const link = (type: string, id: string | null | undefined, permission: string): MepRelatedDocument[] =>
      id === null || id === undefined ? [] : [{ type, id, canOpen: this.session.can(permission) }];
    return [
      ...link('REQUISITION', rfq?.requisitionId, 'purchasing.requisition:read'),
      ...link('PURCHASE_ORDER', rfq?.purchaseOrderId, 'purchasing.order:read'),
    ];
  });

  constructor() {
    effect(() => {
      const id = this.id();
      untracked(() => {
        this.task.set(null);
        this.store.load(id);
      });
    });
  }

  protected open(task: Exclude<Task, null>): void {
    this.store.beginEdit();
    this.task.set(task);
  }

  protected async leaveTask(): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.closeTask();
    }
  }

  protected save(change: RfqChange): void {
    this.store.save(change, () => {
      this.headerForm()?.markSaved();
      this.quoteForm()?.markSaved();
      this.closeTask();
      this.notifier.info({ title: 'header' in change ? 'Đã lưu' : 'Đã ghi báo giá' });
    });
  }

  protected choose(data: RfqCloseRequest): void {
    this.store.transition('close', { data }, ({ body }) => {
      this.closeForm()?.markSaved();
      this.closeTask();
      this.notifier.info({ title: 'Đã lập đơn mua nháp', detail: 'Xem lại đơn rồi gửi duyệt.' });
      if (body.purchaseOrderId !== null) {
        void this.router.navigate(['/purchasing/orders', body.purchaseOrderId]);
      }
    });
  }

  protected cancelRfq(): void {
    askThen(
      this.notifier,
      {
        title: 'Hủy yêu cầu báo giá?',
        message: 'Yêu cầu đã hủy thì không ghi giá và không lập đơn mua từ nó được nữa.',
        acceptLabel: 'Hủy yêu cầu',
        danger: true,
        comment: { label: 'Lý do hủy', required: true, minLength: 10 },
      },
      this.store.doc,
      () => this.store.idle() && this.task() === null,
      ({ comment }) => {
        this.store.transition('cancel', { comment }, () => this.notifier.info({ title: 'Đã hủy yêu cầu báo giá' }));
      },
    );
  }

  private closeTask(): void {
    this.task.set(null);
    this.store.endEdit();
  }
}
