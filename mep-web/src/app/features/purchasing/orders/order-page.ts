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
import { RouterLink } from '@angular/router';
import { ApiClient } from '@api/api-client';
import type { GoodsReceiptLineView, PurchaseOrderView, PurchaseOrderWriteRequest } from '@api/generated';
import { DocumentDesk, DocumentPage } from '@core/approvals';
import { noLine, printout, SHOWN_ITEM_COLUMNS, shownLines } from '@core/documents';
import { ErrorPresenter } from '@core/errors';
import { UnsavedChanges } from '@core/forms';
import { relatedData } from '@core/state';
import { compare, sum } from '@shared/decimal/decimal';
import {
  MepColumn,
  MepDataTable,
  MepDate,
  MepDocumentFrame,
  MepDownloadButton,
  MepLifecycleCan,
  MepLineColumn,
  MepLineGrid,
  MepMoney,
  MepRef,
  MepRelatedDocument,
  MepRelatedDocuments,
} from '@ui';
import { combineLatest, map, of } from 'rxjs';
import { missingStep } from '../common/receipt-missing';
import { OrderForm } from './order-form';
import { OrderStore } from './order.store';

const PRICES: readonly MepLineColumn[] = [
  { field: 'unitPrice', header: 'Đơn giá', kind: 'decimal', decimal: 'unitPrice' },
  { field: 'discountAmount', header: 'Chiết khấu', kind: 'decimal', decimal: 'money' },
  { field: 'amount', header: 'Tiền hàng', kind: 'decimal', decimal: 'money' },
  { field: 'vatRate', header: 'Thuế %', kind: 'decimal', decimal: 'percent' },
  { field: 'vatAmount', header: 'Tiền thuế', kind: 'decimal', decimal: 'money' },
];
/** Đơn đã duyệt mới nhận hàng; hai số theo đơn vị cơ sở của mặt hàng, hàng không đạt cũng tính là đã nhận. */
const RECEIVED: MepLineColumn = {
  field: 'receivedQuantity',
  header: 'Đã nhận',
  kind: 'progress',
  progress: (line) => ({
    done: sum([line['receivedQuantity'] as string, line['rejectedQuantity'] as string]),
    total: line['baseQuantity'] as string,
  }),
};
const REJECTED: MepLineColumn = {
  field: 'rejectedQuantity',
  header: 'Không đạt',
  kind: 'decimal',
  decimal: 'quantity',
};

type ReceiptRow = GoodsReceiptLineView & { missing: string };

const RECEIPT_COLUMNS: readonly MepColumn<ReceiptRow>[] = [
  { field: 'receivedOn', header: 'Ngày nhận', type: 'date' },
  { field: 'itemId', header: 'Mặt hàng', type: 'ref', refKind: 'ITEM' },
  { field: 'baseQuantity', header: 'Đã nhận', type: 'quantity' },
  { field: 'returnedQuantity', header: 'Đã trả', type: 'quantity' },
  { field: 'invoicedQuantity', header: 'Đã có hóa đơn', type: 'quantity' },
  { field: 'creditedQuantity', header: 'Đã giảm công nợ', type: 'quantity' },
  { field: 'missing', header: 'Còn thiếu' },
];

/** Trang của một đơn mua: xem, sửa bản nháp, duyệt, theo dõi nhận hàng, lập phiếu nhập và phiếu trả hàng, đóng đơn. */
@Component({
  selector: 'mep-purchase-order-page',
  imports: [
    MepDataTable,
    MepDate,
    MepDocumentFrame,
    MepDownloadButton,
    MepLineGrid,
    MepMoney,
    MepRef,
    MepRelatedDocuments,
    OrderForm,
    RouterLink,
  ],
  providers: [OrderStore, DocumentDesk, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-frame
      noun="Đơn mua"
      listLink="/purchasing/orders"
      [store]="store"
      [desk]="desk"
      [can]="can()"
      [editing]="editing()"
      (edit)="startEditing()"
    >
      <ng-container actions>
        @if (canReceive()) {
          <a class="mep-button" routerLink="/inventory/moves/new" [queryParams]="moveParams('PURCHASE')"
            >Lập phiếu nhập</a
          >
        }
        @if (canReturnGoods()) {
          <a
            class="mep-button mep-button-secondary"
            routerLink="/inventory/moves/new"
            [queryParams]="moveParams('PURCHASE_RETURN')"
            >Trả hàng</a
          >
        }
        @if (canInvoice()) {
          <a class="mep-button" routerLink="/purchasing/invoices/new" [queryParams]="invoiceParams()">Lập hóa đơn</a>
        }
        @if (canCredit()) {
          <a class="mep-button" routerLink="/purchasing/credit-notes/new" [queryParams]="{ purchaseOrderId: id() }"
            >Lập giảm công nợ</a
          >
        }
        @if (canClose()) {
          <button type="button" class="mep-button mep-button-secondary" [disabled]="!desk.ready()" (click)="close()">
            Đóng đơn
          </button>
        }
        <mep-download-button
          label="Tải bản in"
          fallbackName="ban-in.pdf"
          [load]="print"
          (failed)="presenter.present($event)"
        />
      </ng-container>
      @if (store.doc(); as order) {
        @if (order.closedAt !== null) {
          <p class="mep-note">
            Đơn đã đóng <mep-date [value]="order.closedAt" mode="datetime" />, người đóng:
            <mep-ref kind="USER" [id]="order.closedBy" />. Lý do: {{ order.closeReason }}
          </p>
        }
        @if (editing()) {
          <mep-purchase-order-form
            [order]="order"
            [busy]="store.saving()"
            [error]="store.error()"
            (submitted)="save($event)"
            (cancelled)="stopEditing()"
          />
        } @else {
          @if (freeLines() > 0) {
            <p class="mep-note" data-testid="order-unpriced">
              Có {{ freeLines() }} dòng đơn giá 0. Đơn gửi duyệt được, nhưng hãy chắc rằng đó là hàng không tính tiền.
            </p>
          }
          <dl class="mep-facts">
            <div>
              <dt>Nhà cung cấp</dt>
              <dd><mep-ref kind="SUPPLIER" [id]="order.supplierId" /></dd>
            </div>
            <div>
              <dt>Kho nhận</dt>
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
          <h2>Hàng mua</h2>
          <mep-line-grid
            label="Hàng mua"
            [lines]="lines()"
            [columns]="columns()"
            [createLine]="noLine"
            [readonly]="true"
          />
          @if (order.totalAmount !== null) {
            <dl class="mep-totals">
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
          } @else {
            <p class="mep-form-hint">Bạn không có quyền xem giá mua.</p>
          }
          @if (receipts.failed() || related.failed()) {
            <p class="mep-note" role="alert">
              Chưa tải được các lần nhận hàng và chứng từ liên quan.
              <button type="button" class="mep-link-button" (click)="reloadRelated()">Thử lại</button>
            </p>
          }
          @if (receipts.data().length > 0) {
            <h2>Các lần nhận hàng</h2>
            <mep-data-table
              label="Các lần nhận hàng"
              [columns]="receiptColumns"
              [rows]="receipts.data()"
              [totalItems]="receipts.data().length"
              [page]="0"
              [size]="200"
              [sort]="null"
              [rowLink]="receiptLink()"
            />
          }
          <mep-related-documents [documents]="related.data()" />
        }
      }
    </mep-document-frame>
  `,
})
export class OrderPage extends DocumentPage<PurchaseOrderView, PurchaseOrderWriteRequest, 'close'> {
  /** `?edit=1`: vừa lập từ đề nghị mua, mở sẵn form để điền đơn giá. */
  readonly edit = input<string>();

  protected readonly store = inject(OrderStore);
  protected readonly form = viewChild(OrderForm);

  protected readonly presenter = inject(ErrorPresenter);
  private readonly client = inject(ApiClient);
  protected readonly print = () => printout(this.client, 'purchase-order', this.id());

  protected readonly noLine = noLine;
  protected readonly receiptColumns = RECEIPT_COLUMNS;
  private readonly seesPrices = computed(() => this.session.can('purchasing.price:read'));

  protected readonly can = computed<MepLifecycleCan>(() => {
    const create = this.session.can('purchasing.order:create');
    // Không thấy giá mà sửa thì ghi đè giá đã có bằng ô trống.
    return { ...this.approvalCan(), edit: create && this.seesPrices(), submit: create, delete: create };
  });
  private readonly approved = computed(() => this.store.doc()?.status === 'APPROVED');
  private readonly open = computed(() => this.approved() && this.store.doc()?.closedAt === null);
  private readonly movesStock = computed(() => this.session.can('inventory.stock-move:create'));
  protected readonly canReceive = computed(
    () => this.open() && this.movesStock() && this.store.doc()?.receiptProgress !== 'FULL',
  );
  /** Đơn đã đóng vẫn trả hàng được, miễn là đã nhận hàng đạt. */
  protected readonly canReturnGoods = computed(
    () =>
      this.approved() &&
      this.movesStock() &&
      (this.store.doc()?.lines ?? []).some((line) => compare(line.receivedQuantity, '0') > 0),
  );
  protected readonly canClose = computed(
    () => this.open() && this.store.doc()?.receiptProgress !== 'FULL' && this.session.can('purchasing.order:cancel'),
  );

  protected readonly freeLines = computed(() => {
    const order = this.store.doc();
    return order === null || order.status === 'APPROVED'
      ? 0
      : order.lines.filter((line) => line.unitPrice !== null && compare(line.unitPrice, '0') === 0).length;
  });
  protected readonly columns = computed<readonly MepLineColumn[]>(() => {
    const lines = this.store.doc()?.lines ?? [];
    return [
      ...SHOWN_ITEM_COLUMNS,
      ...(lines.some((line) => line.unitPrice !== null) ? PRICES : []),
      ...(lines.some((line) => line.expectedDate !== null)
        ? [{ field: 'expectedDate', header: 'Hẹn giao', kind: 'date' } as const]
        : []),
      ...(this.approved() ? [RECEIVED] : []),
      ...(lines.some((line) => compare(line.rejectedQuantity, '0') > 0) ? [REJECTED] : []),
    ];
  });
  protected readonly lines = computed(() => shownLines(this.store.doc()?.lines ?? []));

  protected readonly receipts = relatedData<PurchaseOrderView, readonly ReceiptRow[]>(
    this.store.doc,
    ['pur.supplier_invoice', 'pur.supplier_credit_note'],
    [],
    ({ id, status }) =>
      status === 'APPROVED' && this.session.can('purchasing.supplier-invoice:read')
        ? this.store.receipts(id).pipe(map((lines) => lines.map((line) => ({ ...line, missing: missingStep(line) }))))
        : of([]),
  );
  protected readonly canInvoice = computed(
    () =>
      this.seesPrices() &&
      this.session.can('purchasing.supplier-invoice:create') &&
      this.receipts.data().some(({ state }) => state === 'AWAITING_INVOICE'),
  );
  protected readonly canCredit = computed(
    () =>
      this.seesPrices() &&
      this.session.can('purchasing.supplier-credit-note:create') &&
      this.receipts.data().some(({ state }) => state === 'AWAITING_CREDIT_NOTE'),
  );
  /** Theo chiều đi của hàng: đề nghị mua, hỏi giá, phiếu kho, hóa đơn, giảm công nợ. */
  protected readonly related = relatedData<PurchaseOrderView, readonly MepRelatedDocument[]>(
    this.store.doc,
    ['inv.stock_move', 'pur.supplier_invoice', 'pur.supplier_credit_note'],
    [],
    ({ id, status, requisitionId, rfqId }) => {
      const link = (type: string, documentId: string | null, permission: string): MepRelatedDocument[] =>
        documentId === null ? [] : [{ type, id: documentId, canOpen: this.session.can(permission) }];
      const sources = [
        ...link('REQUISITION', requisitionId, 'purchasing.requisition:read'),
        ...link('RFQ', rfqId, 'purchasing.rfq:read'),
      ];
      return status !== 'APPROVED'
        ? of(sources)
        : combineLatest([
            this.session.can('inventory.stock-move:read') ? this.store.moves(id) : of([]),
            this.session.can('purchasing.supplier-invoice:read') ? this.store.invoices(id) : of([]),
            this.session.can('purchasing.supplier-credit-note:read') ? this.store.creditNotes(id) : of([]),
          ]).pipe(map(([moves, invoices, notes]) => [...sources, ...moves, ...invoices, ...notes]));
    },
  );
  protected readonly receiptLink = computed(() =>
    this.session.can('inventory.stock-move:read')
      ? (row: GoodsReceiptLineView): string => `/inventory/moves/${row.stockMoveId}`
      : (): null => null,
  );

  constructor() {
    super();
    this.openDesk({
      type: 'PURCHASE_ORDER',
      noun: 'đơn mua',
      list: '/purchasing/orders',
      history: (id) => this.store.history(id),
    });
    let opened: string | null = null;
    effect(() => {
      const order = this.store.doc();
      if (order?.id !== this.id() || opened === order.id || this.edit() !== '1') {
        return;
      }
      opened = order.id;
      if (order.status === 'DRAFT' && this.can().edit === true) {
        untracked(() => this.startEditing());
      }
    });
  }

  protected moveParams(moveType: string): Record<string, string> {
    return { sourceDocType: 'PURCHASE_ORDER', sourceDocId: this.id(), moveType };
  }

  protected invoiceParams(): Record<string, string | undefined> {
    const order = this.store.doc();
    return { kind: 'GOODS', supplierId: order?.supplierId, orgUnitId: order?.orgUnitId };
  }

  protected reloadRelated(): void {
    this.receipts.reload();
    this.related.reload();
  }

  protected close(): void {
    this.desk.run(
      'close',
      {
        title: 'Đóng đơn mua?',
        message: 'Phần chưa nhận sẽ không nhận nữa. Việc này không lấy lại được.',
        acceptLabel: 'Đóng đơn',
        danger: true,
        comment: { label: 'Lý do đóng', required: true, minLength: 10 },
      },
      'Đã đóng đơn mua',
    );
  }
}
