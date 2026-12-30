import { ChangeDetectionStrategy, Component, computed, inject, linkedSignal, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { DeliveryLineView, ExceptionReason, SalesOrderShortageView, SalesOrderWriteRequest } from '@api/generated';
import { DocumentDesk, DocumentPage } from '@core/approvals';
import { noLine, shownLines } from '@core/documents';
import { UnsavedChanges } from '@core/forms';
import { relatedData } from '@core/state';
import { compare } from '@shared/decimal/decimal';
import { formatQuantity } from '@shared/format';
import {
  MepColumn,
  MepDataTable,
  MepDate,
  MepDocumentFrame,
  MepLifecycleCan,
  MepLineColumn,
  MepLineGrid,
  MepMoney,
  MepQuantity,
  MepRef,
  MepRelatedDocument,
  MepRelatedDocuments,
} from '@ui';
import { combineLatest, map, of } from 'rxjs';
import { SHOWN_PRICED_COLUMNS } from '../common/priced-columns';
import { SalesTotals } from '../common/totals';
import { OrderForm } from './order-form';
import { OpenOrder, OrderStore } from './order.store';

const EXCEPTIONS: Readonly<Record<ExceptionReason, string>> = {
  CREDIT_LIMIT: 'Đơn vượt hạn mức công nợ của khách hàng nên đi luồng duyệt ngoại lệ.',
  DISCOUNT: 'Đơn có chiết khấu vượt mức cho phép nên đi luồng duyệt ngoại lệ.',
  CREDIT_LIMIT_AND_DISCOUNT: 'Đơn vượt hạn mức công nợ và có chiết khấu vượt mức cho phép nên đi luồng duyệt ngoại lệ.',
};

/** Đơn đã duyệt mới có số giữ, số giao, số lập hóa đơn (theo đơn vị cơ sở của mặt hàng). */
const PROGRESS: readonly MepLineColumn[] = [
  { field: 'reservedQuantity', header: 'Đang giữ', kind: 'decimal', decimal: 'quantity' },
  {
    field: 'deliveredQuantity',
    header: 'Đã giao',
    kind: 'progress',
    progress: (line) => ({ done: line['deliveredQuantity'] as string, total: line['baseQuantity'] as string }),
  },
  { field: 'invoicedQuantity', header: 'Đã lập hóa đơn', kind: 'decimal', decimal: 'quantity' },
];

type DeliveryRow = DeliveryLineView & { missing: string };

const DELIVERY_COLUMNS: readonly MepColumn<DeliveryRow>[] = [
  { field: 'deliveredOn', header: 'Ngày giao', type: 'date' },
  { field: 'itemId', header: 'Mặt hàng', type: 'ref', refKind: 'ITEM' },
  { field: 'baseQuantity', header: 'Đã giao', type: 'quantity' },
  { field: 'invoicedQuantity', header: 'Đã lập hóa đơn', type: 'quantity' },
  { field: 'missing', header: 'Còn thiếu' },
];

const missingStep = ({ remainingQuantity }: DeliveryLineView): string =>
  compare(remainingQuantity, '0') > 0 ? `Chờ hóa đơn cho ${formatQuantity(remainingQuantity)}` : 'Đủ chứng từ';

/** Trang của một đơn bán: xem, sửa bản nháp, duyệt, theo dõi giao hàng, lập phiếu xuất, đóng đơn. */
@Component({
  selector: 'mep-order-page',
  imports: [
    MepDataTable,
    MepDate,
    MepDocumentFrame,
    MepLineGrid,
    MepMoney,
    MepQuantity,
    MepRef,
    MepRelatedDocuments,
    OrderForm,
    RouterLink,
    SalesTotals,
  ],
  providers: [OrderStore, DocumentDesk, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-frame
      noun="Đơn bán"
      listLink="/sales/orders"
      [store]="store"
      [desk]="desk"
      [can]="can()"
      [editing]="editing()"
      (edit)="startEditing()"
    >
      <ng-container actions>
        @if (canDeliver()) {
          <a class="mep-button" routerLink="/inventory/moves/new" [queryParams]="moveParams()">Lập phiếu xuất</a>
        }
        @if (canInvoice()) {
          <a class="mep-button" routerLink="/sales/invoices/new" [queryParams]="invoiceParams()">Lập hóa đơn</a>
        }
        @if (canClose()) {
          <button type="button" class="mep-button mep-button-secondary" [disabled]="!desk.ready()" (click)="close()">
            Đóng đơn
          </button>
        }
      </ng-container>
      @if (store.doc(); as order) {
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
          <mep-sales-totals [of]="order" />
          @if (deliveries.failed() || related.failed()) {
            <p class="mep-note" role="alert">
              Chưa tải được các lần giao hàng và chứng từ liên quan.
              <button type="button" class="mep-link-button" (click)="reloadRelated()">Thử lại</button>
            </p>
          }
          @if (deliveries.data().length > 0) {
            <h2>Các lần giao hàng</h2>
            <mep-data-table
              label="Các lần giao hàng"
              [columns]="deliveryColumns"
              [rows]="deliveries.data()"
              [totalItems]="deliveries.data().length"
              [page]="0"
              [size]="200"
              [sort]="null"
              [rowLink]="deliveryLink()"
            />
          }
          <mep-related-documents [documents]="related.data()" />
        }
      }
    </mep-document-frame>
  `,
})
export class OrderPage extends DocumentPage<OpenOrder, SalesOrderWriteRequest, 'close'> {
  protected readonly store = inject(OrderStore);
  protected readonly form = viewChild(OrderForm);

  protected readonly exceptions = EXCEPTIONS;

  protected readonly can = computed<MepLifecycleCan>(() => {
    const create = this.session.can('sales.order:create');
    return {
      ...this.approvalCan(),
      edit: create && this.store.doc()?.openingRef === null,
      submit: create,
      delete: create,
    };
  });
  private readonly approved = computed(() => this.store.doc()?.status === 'APPROVED');
  private readonly open = computed(() => this.approved() && this.store.doc()?.closedAt === null);
  protected readonly canDeliver = computed(
    () =>
      this.open() && this.store.doc()?.deliveryProgress !== 'FULL' && this.session.can('inventory.stock-move:create'),
  );
  protected readonly canClose = computed(() => this.open() && this.session.can('sales.order:cancel'));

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

  protected readonly columns = computed(() =>
    this.approved() ? [...SHOWN_PRICED_COLUMNS, ...PROGRESS] : SHOWN_PRICED_COLUMNS,
  );
  protected readonly lines = computed(() => shownLines(this.store.doc()?.lines ?? []));
  protected readonly noLine = noLine;

  protected readonly deliveryColumns = DELIVERY_COLUMNS;
  protected readonly deliveries = relatedData<OpenOrder, readonly DeliveryRow[]>(
    this.store.doc,
    ['sal.invoice', 'sal.sales_return'],
    [],
    ({ id, deliveryProgress }) =>
      deliveryProgress !== 'NONE' && this.session.can('sales.invoice:read')
        ? this.store.deliveries(id).pipe(map((rows) => rows.map((row) => ({ ...row, missing: missingStep(row) }))))
        : of([]),
  );
  /** Có hàng đã giao chưa lên hóa đơn; đơn đã đóng vẫn lập được cho phần đã giao. */
  protected readonly canInvoice = computed(
    () =>
      this.session.can('sales.invoice:create') &&
      this.deliveries.data().some(({ remainingQuantity }) => compare(remainingQuantity, '0') > 0),
  );
  protected readonly deliveryLink = computed(() =>
    this.session.can('inventory.stock-move:read')
      ? (row: DeliveryLineView): string => `/inventory/moves/${row.stockMoveId}`
      : (): null => null,
  );
  /** Theo chiều đi của hàng: báo giá, phiếu xuất, hóa đơn, trả lại. */
  protected readonly related = relatedData<OpenOrder, readonly MepRelatedDocument[]>(
    this.store.doc,
    ['inv.stock_move', 'sal.invoice', 'sal.sales_return'],
    [],
    ({ id, status, quotationId }) => {
      const sources: MepRelatedDocument[] =
        quotationId === null
          ? []
          : [{ type: 'QUOTATION', id: quotationId, canOpen: this.session.can('sales.quote:read') }];
      return status !== 'APPROVED'
        ? of(sources)
        : combineLatest([
            this.session.can('inventory.stock-move:read') ? this.store.moves(id) : of([]),
            this.session.can('sales.invoice:read') ? this.store.invoices(id) : of([]),
            this.session.can('sales.return:read') ? this.store.returns(id) : of([]),
          ]).pipe(map(([moves, invoices, returns]) => [...sources, ...moves, ...invoices, ...returns]));
    },
  );

  constructor() {
    super();
    this.openDesk({
      type: 'SALES_ORDER',
      noun: 'đơn bán',
      list: '/sales/orders',
      history: (id) => this.store.history(id),
    });
  }

  protected moveParams(): Record<string, string> {
    return { sourceDocType: 'SALES_ORDER', sourceDocId: this.id(), moveType: 'SALES' };
  }

  protected invoiceParams(): Record<string, string> {
    const { customerId = '', orgUnitId = '' } = this.store.doc() ?? {};
    return { customerId, orgUnitId, salesOrderId: this.id() };
  }

  protected reloadRelated(): void {
    this.deliveries.reload();
    this.related.reload();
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
}
