import { ChangeDetectionStrategy, Component, computed, inject, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { ApiClient } from '@api/api-client';
import type { SalesInvoiceReplacementRequest, SalesInvoiceView, SalesInvoiceWriteRequest } from '@api/generated';
import { DocumentDesk, DocumentPage } from '@core/approvals';
import { noLine, receiptsOf, relatedDocuments, shownLines } from '@core/documents';
import { ErrorPresenter } from '@core/errors';
import { UnsavedChanges } from '@core/forms';
import { relatedData } from '@core/state';
import {
  MepDate,
  MepDocumentFrame,
  MepDocumentLink,
  MepLifecycleCan,
  MepLineColumn,
  MepLineGrid,
  MepRef,
  MepRelatedDocuments,
  type MepRelatedDocument,
} from '@ui';
import { of } from 'rxjs';
import {
  CANCEL_QUESTION,
  EInvoiceActions,
  EInvoiceNote,
  issueState,
  reissueQuestion,
  vatText,
} from '../common/einvoice';
import { INVOICE_KIND } from '../common/names';
import { SalesTotals } from '../common/totals';
import { InvoiceForm } from './invoice-form';
import { InvoiceChanges, InvoiceStore, ReturnOfInvoice } from './invoice.store';
import { ReplacementForm } from './replacement-form';
import { replacedInvoice } from './replacement-source';

const AMOUNTS: readonly MepLineColumn[] = [
  { field: 'quantity', header: 'Số lượng', kind: 'decimal', decimal: 'quantity' },
  { field: 'unitPrice', header: 'Đơn giá', kind: 'decimal', decimal: 'unitPrice' },
  { field: 'amount', header: 'Tiền, chưa thuế', kind: 'decimal', decimal: 'money' },
  { field: 'vatText', header: 'Thuế', kind: 'text', maxLength: 100 },
  { field: 'vatAmount', header: 'Tiền thuế', kind: 'decimal', decimal: 'money' },
];
const GOODS_COLUMNS: readonly MepLineColumn[] = [
  { field: 'deliveredOn', header: 'Ngày giao', kind: 'date' },
  { field: 'itemId', header: 'Mặt hàng', kind: 'ref', refKind: 'ITEM' },
  ...AMOUNTS,
];
const INCOME_COLUMNS: readonly MepLineColumn[] = [
  { field: 'description', header: 'Nội dung', kind: 'text', maxLength: 500 },
  { field: 'unit', header: 'ĐVT', kind: 'text', maxLength: 50 },
  { field: 'accountCode', header: 'Tài khoản', kind: 'text', maxLength: 20 },
  ...AMOUNTS,
];

/** Trang của một hóa đơn bán: xem, sửa bản nháp, duyệt, theo dõi phát hành, lập thay thế hoặc trả lại (thiết kế C2 mục 6.2). */
@Component({
  selector: 'mep-sales-invoice-page',
  imports: [
    EInvoiceActions,
    EInvoiceNote,
    InvoiceForm,
    MepDate,
    MepDocumentFrame,
    MepDocumentLink,
    MepLineGrid,
    MepRef,
    MepRelatedDocuments,
    ReplacementForm,
    RouterLink,
    SalesTotals,
  ],
  providers: [InvoiceStore, DocumentDesk, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-frame
      noun="Hóa đơn bán"
      listLink="/sales/invoices"
      [store]="store"
      [desk]="desk"
      [can]="can()"
      [editing]="editing()"
      (edit)="startEditing()"
    >
      <ng-container actions>
        <mep-einvoice-actions
          [state]="issue()"
          [canManage]="canManage()"
          [ready]="desk.ready()"
          [xml]="xml"
          (reissue)="reissue()"
          (cancelIssue)="cancelIssue()"
          (failed)="presenter.present($event)"
        />
        @if (canCollect()) {
          <a class="mep-button" routerLink="/finance/receipts/new" [queryParams]="receipt()">Lập phiếu thu</a>
        }
        @if (canReturn()) {
          <a
            class="mep-button mep-button-secondary"
            routerLink="/sales/returns/new"
            [queryParams]="{ invoiceId: id() }"
          >
            Lập trả lại, giảm giá
          </a>
        }
        @if (canReplace()) {
          <a class="mep-button mep-button-secondary" [routerLink]="['/sales/invoices', id(), 'replace']">
            Lập thay thế
          </a>
        }
      </ng-container>
      @if (store.doc(); as invoice) {
        @if (invoice.replacementId !== null) {
          <p class="mep-note" data-testid="invoice-replaced">
            Đã có hóa đơn thay thế:
            <mep-document-link type="SALES_INVOICE" [id]="invoice.replacementId" />
          </p>
        }
        @if (editing()) {
          @if (invoice.replacement === null) {
            <mep-sales-invoice-form
              [kind]="invoice.kind"
              [invoice]="invoice"
              [busy]="store.saving()"
              [error]="store.error()"
              (submitted)="saveContent($event)"
              (cancelled)="stopEditing()"
            />
          } @else if (replaced.data(); as loaded) {
            <mep-replacement-form
              [old]="loaded.old"
              [draft]="invoice"
              [customer]="loaded.customer"
              [busy]="store.saving()"
              [error]="store.error()"
              (submitted)="saveReplacement($event)"
              (cancelled)="stopEditing()"
            />
          }
        } @else {
          <mep-einvoice-note [of]="invoice" />
          <dl class="mep-facts">
            <div>
              <dt>Khách hàng</dt>
              <dd><mep-ref kind="CUSTOMER" [id]="invoice.customerId" /></dd>
            </div>
            @if (invoice.buyer; as buyer) {
              <div>
                <dt>Người mua trên hóa đơn</dt>
                <dd>
                  {{ buyer.name }}
                  @if (buyer.taxCode !== null) {
                    , mã số thuế {{ buyer.taxCode }}
                  }
                  @if (buyer.address !== null) {
                    , {{ buyer.address }}
                  }
                </dd>
              </div>
            }
            <div>
              <dt>Loại</dt>
              <dd>{{ kinds[invoice.kind] }}</dd>
            </div>
            <div>
              <dt>Đơn vị</dt>
              <dd><mep-ref kind="ORG_UNIT" [id]="invoice.orgUnitId" /></dd>
            </div>
            <div>
              <dt>Ngày hóa đơn</dt>
              <dd><mep-date [value]="invoice.docDate" /></dd>
            </div>
            <div>
              <dt>Hạn thu tiền</dt>
              <dd>
                @if (invoice.dueDate !== null) {
                  <mep-date [value]="invoice.dueDate" />
                } @else {
                  {{ invoice.paymentTermDays }} ngày từ ngày phát hành
                }
              </dd>
            </div>
            @if (invoice.replacement; as replacement) {
              <div>
                <dt>Thay thế cho</dt>
                <dd><mep-document-link type="SALES_INVOICE" [id]="replacement.replacesId" /></dd>
              </div>
              <div>
                <dt>Lý do thay thế</dt>
                <dd>{{ replacement.reason }}</dd>
              </div>
              @if (replacement.agreementNo !== null) {
                <div>
                  <dt>Văn bản thỏa thuận</dt>
                  <dd>{{ replacement.agreementNo }}, ngày <mep-date [value]="replacement.agreementDate" /></dd>
                </div>
              }
            }
            <div>
              <dt>Diễn giải</dt>
              <dd>{{ invoice.description }}</dd>
            </div>
          </dl>
          <h2>{{ invoice.kind === 'GOODS' ? 'Hàng bán' : 'Khoản thu' }}</h2>
          <mep-line-grid
            label="Dòng của hóa đơn"
            [lines]="lines()"
            [columns]="columns()"
            [createLine]="noLine"
            [readonly]="true"
          />
          <mep-sales-totals [of]="invoice" />
          @if (replaced.failed() || returns.failed() || receipts.failed()) {
            <p class="mep-note" role="alert">
              Chưa tải được chứng từ liên quan.
              <button type="button" class="mep-link-button" (click)="reloadRelated()">Thử lại</button>
            </p>
          }
          <mep-related-documents [documents]="related()" />
        }
      }
    </mep-document-frame>
  `,
})
export class InvoicePage extends DocumentPage<SalesInvoiceView, InvoiceChanges, 'reissue' | 'cancel'> {
  protected readonly store = inject(InvoiceStore);
  private readonly client = inject(ApiClient);
  protected readonly presenter = inject(ErrorPresenter);
  private readonly contentForm = viewChild(InvoiceForm);
  private readonly replacementForm = viewChild(ReplacementForm);
  protected readonly form = computed(() => this.contentForm() ?? this.replacementForm());

  protected readonly noLine = noLine;
  protected readonly kinds = INVOICE_KIND;
  protected readonly xml = () => this.store.xml(this.id());

  private readonly canCreate = computed(() => this.session.can('sales.invoice:create'));
  protected readonly canManage = computed(() => this.session.can('sales.invoice:approve'));
  /** Hóa đơn cũ, chỉ cần khi sửa bản nháp hóa đơn thay thế. */
  protected readonly replaced = replacedInvoice(
    computed(() => {
      const invoice = this.store.doc();
      return invoice?.status === 'DRAFT' ? (invoice.replacement?.replacesId ?? null) : null;
    }),
  );
  protected readonly can = computed<MepLifecycleCan>(() => {
    const create = this.canCreate();
    return {
      ...this.approvalCan(),
      edit: create && (this.store.doc()?.replacement === null || this.replaced.data() !== null),
      submit: create,
      delete: create,
    };
  });
  protected readonly issue = computed(() => {
    const invoice = this.store.doc();
    return invoice === null ? null : issueState(invoice, invoice.cancellation !== null);
  });

  protected readonly returns = relatedData<SalesInvoiceView, readonly ReturnOfInvoice[]>(
    this.store.doc,
    ['sal.sales_return'],
    [],
    ({ id, einvoiceStatus }) =>
      einvoiceStatus === 'ISSUED' && this.session.can('sales.return:read') ? this.store.returns(id) : of([]),
  );
  private readonly current = computed(() => {
    const invoice = this.store.doc();
    return invoice?.status === 'POSTED' && invoice.replacementId === null ? invoice : null;
  });
  /** Các phiếu thu đã đóng hóa đơn này. */
  protected readonly receipts = relatedData<SalesInvoiceView, readonly MepRelatedDocument[]>(
    this.store.doc,
    ['fin.receipt'],
    [],
    ({ id, status }) =>
      status === 'POSTED' && this.session.can('finance.receipt:read') ? receiptsOf(this.client, id) : of([]),
  );
  protected readonly canCollect = computed(
    () =>
      this.current() !== null &&
      (this.session.can('finance.receipt:create') || this.session.can('finance.bank-receipt:create')),
  );
  /** Phiếu thu mở ra với khách hàng và hóa đơn này đã chọn. */
  protected readonly receipt = computed(() => ({
    kind: 'CUSTOMER',
    customerId: this.store.doc()?.customerId,
    settleDocId: this.id(),
  }));
  protected readonly canReturn = computed(
    () => this.current()?.kind === 'GOODS' && this.session.can('sales.return:create'),
  );
  /** Đã có hàng trả lại, giảm giá thì lõi không cho thay thế: không mời bấm để rồi báo lỗi. */
  protected readonly canReplace = computed(
    () => this.current() !== null && this.canCreate() && this.returns.data().every(({ cancelled }) => cancelled),
  );

  protected readonly columns = computed(() =>
    this.store.doc()?.kind === 'OTHER_INCOME' ? INCOME_COLUMNS : GOODS_COLUMNS,
  );
  protected readonly lines = computed(() => {
    const invoice = this.store.doc();
    const rows = invoice === null ? [] : invoice.kind === 'GOODS' ? invoice.lines : invoice.incomeLines;
    return shownLines(rows.map((line) => ({ ...line, vatText: vatText(line) })));
  });
  /** Theo chiều đi của hàng: đơn bán, phiếu xuất, rồi hàng trả lại. */
  protected readonly related = computed(() => {
    const lines = this.store.doc()?.lines ?? [];
    return [
      ...relatedDocuments(
        'SALES_ORDER',
        lines.map(({ salesOrderId }) => salesOrderId),
        this.session.can('sales.order:read'),
      ),
      ...relatedDocuments(
        'STOCK_ISSUE',
        lines.map(({ stockMoveId }) => stockMoveId),
        this.session.can('inventory.stock-move:read'),
      ),
      ...this.returns.data(),
      ...this.receipts.data(),
    ];
  });

  constructor() {
    super();
    this.openDesk({
      type: 'SALES_INVOICE',
      noun: 'hóa đơn bán',
      list: '/sales/invoices',
      history: (id) => this.store.history(id),
      approveQuestion: () => ({
        message:
          'Duyệt đủ cấp là gửi phát hành hóa đơn điện tử ngay. Hóa đơn đã phát hành thì không sửa, xóa được, chỉ lập hóa đơn thay thế hoặc chứng từ trả lại, giảm giá.',
      }),
    });
  }

  protected saveContent(content: SalesInvoiceWriteRequest): void {
    this.save({ content });
  }

  protected saveReplacement(replacement: SalesInvoiceReplacementRequest): void {
    this.save({ replacement, replaces: this.store.doc()?.replacement?.replacesId ?? '' });
  }

  protected reissue(): void {
    this.desk.run('reissue', reissueQuestion(this.issue()), 'Đã gửi lại, đang chờ kết quả');
  }

  protected cancelIssue(): void {
    const invoice = this.store.doc();
    const effect =
      invoice?.replacement != null
        ? 'Hóa đơn cũ vẫn còn hiệu lực.'
        : invoice?.kind === 'GOODS'
          ? 'Hàng đã giao trở lại danh sách chờ lập hóa đơn.'
          : 'Cần thu tiền thì lập hóa đơn khác.';
    this.desk.run(
      'cancel',
      {
        ...CANCEL_QUESTION,
        title: 'Hủy hóa đơn bán?',
        message: `Hóa đơn giữ số nhưng hết tác dụng, không lấy lại được. ${effect}`,
      },
      'Đã hủy hóa đơn bán',
    );
  }

  protected reloadRelated(): void {
    this.replaced.reload();
    this.returns.reload();
    this.receipts.reload();
  }
}
