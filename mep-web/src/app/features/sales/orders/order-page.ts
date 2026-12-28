import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  linkedSignal,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { FormArray, FormControl, FormGroup } from '@angular/forms';
import { Router } from '@angular/router';
import type { ExceptionReason, SalesOrderShortageView, SalesOrderWriteRequest } from '@api/generated';
import { DocumentDesk } from '@core/approvals';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { Notifier } from '@shared/notify/notifier';
import {
  MepApprovalHistory,
  MepApprovalNote,
  MepDate,
  MepDocumentStatus,
  MepLifecycleActions,
  MepLifecycleCan,
  MepLineColumn,
  MepLineGrid,
  MepMoney,
  MepPageHeader,
  MepQuantity,
  MepRef,
} from '@ui';
import { EMPTY } from 'rxjs';
import { OrderForm } from './order-form';
import { OpenOrder, OrderStore } from './order.store';

const EXCEPTIONS: Readonly<Record<ExceptionReason, string>> = {
  CREDIT_LIMIT: 'Đơn vượt hạn mức công nợ của khách hàng nên đi luồng duyệt ngoại lệ.',
  DISCOUNT: 'Đơn có chiết khấu vượt mức cho phép nên đi luồng duyệt ngoại lệ.',
  CREDIT_LIMIT_AND_DISCOUNT: 'Đơn vượt hạn mức công nợ và có chiết khấu vượt mức cho phép nên đi luồng duyệt ngoại lệ.',
};

const LINES: readonly MepLineColumn[] = [
  { field: 'itemId', header: 'Mặt hàng', kind: 'lookup', refKind: 'ITEM', search: () => EMPTY },
  { field: 'uomId', header: 'ĐVT', kind: 'select', refKind: 'UOM', options: [] },
  { field: 'quantity', header: 'Số lượng', kind: 'decimal', decimal: 'quantity' },
  { field: 'unitPrice', header: 'Đơn giá', kind: 'decimal', decimal: 'unitPrice' },
  { field: 'discountPercent', header: 'CK %', kind: 'decimal', decimal: 'percent' },
  { field: 'amount', header: 'Tiền hàng', kind: 'decimal', decimal: 'money' },
  { field: 'vatRate', header: 'Thuế %', kind: 'decimal', decimal: 'percent' },
  { field: 'vatAmount', header: 'Tiền thuế', kind: 'decimal', decimal: 'money' },
];
/** Đơn đã duyệt mới có số giữ, số giao, số lập hóa đơn (theo đơn vị cơ sở của mặt hàng). */
const PROGRESS: readonly MepLineColumn[] = [
  { field: 'reservedQuantity', header: 'Đang giữ', kind: 'decimal', decimal: 'quantity' },
  { field: 'deliveredQuantity', header: 'Đã giao', kind: 'decimal', decimal: 'quantity' },
  { field: 'invoicedQuantity', header: 'Đã lập hóa đơn', kind: 'decimal', decimal: 'quantity' },
];

/** Trang của một đơn bán: xem, sửa bản nháp, gửi duyệt, duyệt, trả về, đóng. */
@Component({
  selector: 'mep-order-page',
  imports: [
    MepApprovalHistory,
    MepApprovalNote,
    MepDate,
    MepDocumentStatus,
    MepLifecycleActions,
    MepLineGrid,
    MepMoney,
    MepPageHeader,
    MepQuantity,
    MepRef,
    OrderForm,
  ],
  providers: [OrderStore, DocumentDesk, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (store.doc(); as order) {
      <mep-page-header
        backLink="/sales/orders"
        backLabel="Đơn bán"
        [title]="order.docNo === null ? 'Đơn bán chưa có số' : 'Đơn bán ' + order.docNo"
      >
        <mep-document-status status [status]="order.status" />
        <ng-container actions>
          @if (!editing()) {
            <mep-lifecycle-actions
              [status]="order.status"
              [can]="can()"
              [busy]="!desk.ready()"
              (edit)="startEditing()"
              (submitForApproval)="desk.submit()"
              (approve)="desk.approve()"
              (approveByException)="desk.approveByException()"
              (returnToDraft)="desk.returnToDraft()"
              (delete)="desk.remove()"
            />
            @if (canClose()) {
              <button
                type="button"
                class="mep-button mep-button-secondary"
                [disabled]="!desk.ready()"
                (click)="close()"
              >
                Đóng đơn
              </button>
            }
          }
        </ng-container>
        <mep-approval-note [approval]="desk.approval()" />
      </mep-page-header>
      @if (desk.failed()) {
        <p class="mep-note" role="alert">
          Chưa tải được trạng thái duyệt và lịch sử của đơn.
          <button type="button" class="mep-link-button" (click)="desk.reload()">Thử lại</button>
        </p>
      }
      @if (order.closedAt !== null) {
        <p class="mep-note">
          Đơn đã đóng <mep-date [value]="order.closedAt" mode="datetime" />, người đóng:
          <mep-ref kind="USER" [id]="order.closedBy" />. Lý do: {{ order.closeReason }}
        </p>
      }
      @if (order.exceptionReason; as reason) {
        <p class="mep-note" data-testid="order-exception">
          {{ exceptions[reason] }}
          @if (order.creditExposure !== null && reason !== 'DISCOUNT') {
            Hạn mức <mep-money [value]="order.creditLimit" />, mức dùng lúc gửi duyệt (gồm đơn này)
            <mep-money [value]="order.creditExposure" />.
          }
        </p>
      }
      @if (shortages().length > 0) {
        <div class="mep-note" data-testid="order-shortages">
          Kho chưa đủ hàng cho đơn này. Đơn vẫn được duyệt; lúc duyệt hệ thống giữ phần đang có.
          <ul>
            @for (item of shortages(); track item.itemId) {
              <li>
                <mep-ref kind="ITEM" [id]="item.itemId" />: cần <mep-quantity [value]="item.required" />, còn bán được
                <mep-quantity [value]="item.available" />
              </li>
            }
          </ul>
        </div>
      }
      @if (editing()) {
        <mep-order-form
          [order]="order"
          [busy]="store.saving()"
          [error]="store.error()"
          (submitted)="save($event)"
          (cancelled)="stopEditing()"
        />
      } @else {
        <dl class="mep-facts">
          <div>
            <dt>Khách hàng</dt>
            <dd><mep-ref kind="CUSTOMER" [id]="order.customerId" /></dd>
          </div>
          <div>
            <dt>Kho xuất</dt>
            <dd><mep-ref kind="WAREHOUSE" [id]="order.warehouseId" /></dd>
          </div>
          <div>
            <dt>Đơn vị</dt>
            <dd><mep-ref kind="ORG_UNIT" [id]="order.orgUnitId" /></dd>
          </div>
          <div>
            <dt>Ngày đơn</dt>
            <dd><mep-date [value]="order.docDate" /></dd>
          </div>
          <div>
            <dt>Ngày giao dự kiến</dt>
            <dd><mep-date [value]="order.deliveryDate" /></dd>
          </div>
          @if (order.openingRef !== null) {
            <div>
              <dt>Số đơn ở sổ cũ</dt>
              <dd>{{ order.openingRef }}</dd>
            </div>
          }
          <div>
            <dt>Diễn giải</dt>
            <dd>{{ order.description }}</dd>
          </div>
        </dl>
        @if (order.openingRef !== null && order.status === 'DRAFT') {
          <p class="mep-note">Đơn nhập từ sổ cũ không sửa được. Sai thì xóa bản nháp rồi nhập lại từ tệp.</p>
        }
        <h2>Hàng bán</h2>
        <mep-line-grid
          label="Hàng bán"
          [lines]="lines()"
          [columns]="columns()"
          [createLine]="noLine"
          [readonly]="true"
        />
        <dl class="mep-order-totals">
          <div>
            <dt>Tiền hàng</dt>
            <dd><mep-money [value]="order.amount" /></dd>
          </div>
          <div>
            <dt>Thuế giá trị gia tăng</dt>
            <dd><mep-money [value]="order.vatAmount" /></dd>
          </div>
          <div>
            <dt>Tổng cộng</dt>
            <dd data-testid="order-total"><mep-money [value]="order.totalAmount" /></dd>
          </div>
        </dl>
        <h2>Lịch sử</h2>
        <mep-approval-history [entries]="desk.history()" />
      }
    } @else if (store.error(); as error) {
      <mep-page-header title="Đơn bán" backLink="/sales/orders" backLabel="Đơn bán" />
      <p role="alert">
        Không mở được đơn bán. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
  styles: `
    ul {
      margin: 0.25rem 0 0;
    }
    .mep-order-totals {
      display: grid;
      gap: 0.25rem;
      justify-content: end;
      margin: 0.75rem 0 0;
    }
    .mep-order-totals div {
      display: grid;
      grid-template-columns: minmax(0, 12rem) minmax(6rem, 10rem);
      text-align: right;
    }
    .mep-order-totals dd {
      margin: 0;
    }
    .mep-order-totals div:last-child {
      font-weight: 600;
    }
  `,
})
export class OrderPage implements TracksUnsavedChanges {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(OrderStore);
  protected readonly desk = inject<DocumentDesk<OpenOrder, 'close'>>(DocumentDesk);
  private readonly session = inject(SessionStore);
  private readonly notifier = inject(Notifier);
  private readonly router = inject(Router);
  private readonly form = viewChild(OrderForm);

  protected readonly exceptions = EXCEPTIONS;
  protected readonly editing = signal(false);

  protected readonly can = computed<MepLifecycleCan>(() => {
    const create = this.session.can('sales.order:create');
    const approval = this.desk.approval();
    return {
      edit: create && this.store.doc()?.openingRef === null,
      submit: create,
      delete: create,
      approve: approval?.canApprove === true,
      approveByException: approval?.canApprove === false && approval.exceptionAllowed,
      returnToDraft: approval?.canReturn === true,
    };
  });
  protected readonly canClose = computed(() => {
    const order = this.store.doc();
    return order?.status === 'APPROVED' && order.closedAt === null && this.session.can('sales.order:cancel');
  });

  /** Hàng thiếu chỉ có ở phản hồi của lần gửi duyệt; giữ lại qua các lần tải ngầm cho tới khi đơn hết chờ duyệt. */
  protected readonly shortages = linkedSignal<OpenOrder | null, readonly SalesOrderShortageView[]>({
    source: this.store.doc,
    computation: (order, previous) => {
      if (order?.shortages !== undefined) {
        return order.shortages;
      }
      const same = order?.status === 'PENDING_APPROVAL' && previous?.source?.id === order.id;
      return same ? previous.value : [];
    },
  });

  protected readonly columns = computed(() => {
    const status = this.store.doc()?.status;
    return status === 'APPROVED' || status === 'POSTED' ? [...LINES, ...PROGRESS] : LINES;
  });
  protected readonly lines = computed(
    () =>
      new FormArray<FormGroup>(
        (this.store.doc()?.lines ?? []).map(
          (line) =>
            new FormGroup(
              Object.fromEntries(Object.entries(line).map(([field, value]) => [field, new FormControl(value)])),
            ),
        ),
      ),
  );
  protected readonly noLine = (): FormGroup => new FormGroup({});

  constructor() {
    this.desk.open({
      type: 'SALES_ORDER',
      noun: 'đơn bán',
      store: this.store,
      history: (id) => this.store.history(id),
      removed: () => void this.router.navigate(['/sales/orders']),
    });
    effect(() => {
      const id = this.id();
      untracked(() => {
        this.editing.set(false);
        this.store.load(id);
      });
    });
  }

  protected startEditing(): void {
    this.store.beginEdit();
    this.editing.set(true);
  }

  protected async stopEditing(): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.closeForm();
    }
  }

  protected save(value: SalesOrderWriteRequest): void {
    this.store.save(value, () => {
      this.form()?.markSaved();
      this.closeForm();
      this.notifier.info({ title: 'Đã lưu nháp' });
    });
  }

  protected close(): void {
    this.desk.run(
      'close',
      {
        title: 'Đóng đơn bán?',
        message: 'Hàng đang giữ được nhả ra và đơn không giao thêm được nữa. Việc này không lấy lại được.',
        acceptLabel: 'Đóng đơn',
        danger: true,
        comment: { label: 'Lý do đóng', required: true, minLength: 10 },
      },
      'Đã đóng đơn bán',
    );
  }

  private closeForm(): void {
    this.editing.set(false);
    this.store.endEdit();
  }
}
