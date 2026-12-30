import { ChangeDetectionStrategy, Component, computed, inject, viewChild } from '@angular/core';
import { ApiClient } from '@api/api-client';
import type { SupplierCreditNoteView, SupplierCreditNoteWriteRequest } from '@api/generated';
import { askReversal, DocumentDesk, DocumentPage } from '@core/approvals';
import { UnsavedChanges } from '@core/forms';
import { relatedData } from '@core/state';
import {
  MepDate,
  MepDocumentFrame,
  MepDocumentLink,
  MepLifecycleCan,
  MepLineColumn,
  MepLineGrid,
  MepMoney,
  MepRef,
  MepRelatedDocuments,
} from '@ui';
import { of } from 'rxjs';
import { noLine, shownLines } from '../common/lines';
import { CREDIT_KIND, paperNumber } from '../common/names';
import { relatedDocuments } from '../common/queries';
import { CreditNoteForm } from './credit-note-form';
import { CreditedInvoice, creditedInvoice, CreditNoteStore } from './credit-note.store';

const ITEM: MepLineColumn = { field: 'itemId', header: 'Mặt hàng', kind: 'ref', refKind: 'ITEM' };
const QUANTITY: MepLineColumn = { field: 'quantity', header: 'Số trả', kind: 'decimal', decimal: 'quantity' };
const AMOUNTS: readonly MepLineColumn[] = [
  { field: 'amount', header: 'Tiền giảm, chưa thuế', kind: 'decimal', decimal: 'money' },
  { field: 'vatRate', header: 'Thuế %', kind: 'decimal', decimal: 'percent' },
  { field: 'vatAmount', header: 'Tiền thuế', kind: 'decimal', decimal: 'money' },
];

/** Trang của một chứng từ giảm công nợ: xem, sửa bản nháp, duyệt, lập phiếu đảo. */
@Component({
  selector: 'mep-credit-note-page',
  imports: [
    CreditNoteForm,
    MepDate,
    MepDocumentFrame,
    MepDocumentLink,
    MepLineGrid,
    MepMoney,
    MepRef,
    MepRelatedDocuments,
  ],
  providers: [CreditNoteStore, DocumentDesk, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-frame
      noun="Giảm công nợ nhà cung cấp"
      listLink="/purchasing/credit-notes"
      [store]="store"
      [desk]="desk"
      [can]="can()"
      [editing]="editing()"
      (edit)="startEditing()"
    >
      <ng-container actions>
        @if (canReverse()) {
          <button type="button" class="mep-button mep-button-secondary" [disabled]="!desk.ready()" (click)="reverse()">
            Lập phiếu đảo
          </button>
        }
      </ng-container>
      @if (store.doc(); as note) {
        @if (editing()) {
          @if (source.data(); as loaded) {
            <mep-credit-note-form
              [source]="loaded"
              [note]="note"
              [busy]="store.saving()"
              [error]="store.error()"
              (submitted)="save($event)"
              (cancelled)="stopEditing()"
            />
          }
        } @else {
          @for (warning of note.warnings; track warning) {
            <p class="mep-note">{{ warning }}</p>
          }
          @if (note.status === 'APPROVED') {
            <p class="mep-form-hint" role="status">Đã duyệt, đang chờ ghi sổ. Ghi sổ xong mới lập được phiếu đảo.</p>
          }
          <dl class="mep-facts">
            <div>
              <dt>Nhà cung cấp</dt>
              <dd><mep-ref kind="SUPPLIER" [id]="note.supplierId" /></dd>
            </div>
            <div>
              <dt>Loại</dt>
              <dd>{{ kindText() }}</dd>
            </div>
            <div>
              <dt>Hóa đơn được giảm</dt>
              <dd>
                @if (canOpenInvoice()) {
                  <mep-document-link type="SUPPLIER_INVOICE" [id]="note.supplierInvoiceId" />
                } @else {
                  <mep-ref kind="DOCUMENT" [id]="note.supplierInvoiceId" show="code" />
                }
              </dd>
            </div>
            <div>
              <dt>Hóa đơn điều chỉnh</dt>
              <dd>{{ paperNo() }}, ngày <mep-date [value]="note.invoiceDate" /></dd>
            </div>
            <div>
              <dt>Ngày chứng từ</dt>
              <dd><mep-date [value]="note.docDate" /></dd>
            </div>
            <div>
              <dt>Đơn vị</dt>
              <dd><mep-ref kind="ORG_UNIT" [id]="note.orgUnitId" /></dd>
            </div>
            @if (note.reversalOfId !== null) {
              <div>
                <dt>Đảo của</dt>
                <dd><mep-document-link type="SUPPLIER_CREDIT_NOTE" [id]="note.reversalOfId" /></dd>
              </div>
            }
            @if (note.reversedById !== null) {
              <div>
                <dt>Phiếu đảo</dt>
                <dd><mep-document-link type="SUPPLIER_CREDIT_NOTE" [id]="note.reversedById" /></dd>
              </div>
            }
            <div>
              <dt>Diễn giải</dt>
              <dd>{{ note.description }}</dd>
            </div>
          </dl>
          <h2>{{ note.kind === 'RETURN' ? 'Hàng trả lại' : 'Hàng được giảm giá' }}</h2>
          <mep-line-grid
            label="Hàng của chứng từ"
            [lines]="lines()"
            [columns]="columns()"
            [createLine]="noLine"
            [readonly]="true"
          />
          @if (note.totalAmount !== null) {
            <dl class="mep-totals">
              <div>
                <dt>Tiền trước thuế</dt>
                <dd><mep-money [value]="note.amount" /></dd>
              </div>
              <div>
                <dt>Thuế giá trị gia tăng</dt>
                <dd><mep-money [value]="note.vatAmount" /></dd>
              </div>
              <div>
                <dt>Tổng cộng</dt>
                <dd data-testid="credit-note-total"><mep-money [value]="note.totalAmount" /></dd>
              </div>
            </dl>
          } @else {
            <p class="mep-form-hint">Bạn không có quyền xem giá mua.</p>
          }
          @if (source.failed()) {
            <p class="mep-note" role="alert">
              Chưa tải được hóa đơn gốc.
              <button type="button" class="mep-link-button" (click)="source.reload()">Thử lại</button>
            </p>
          }
          <mep-related-documents [documents]="related()" />
        }
      }
    </mep-document-frame>
  `,
})
export class CreditNotePage extends DocumentPage<SupplierCreditNoteView, SupplierCreditNoteWriteRequest, 'reverse'> {
  protected readonly store = inject(CreditNoteStore);
  protected readonly form = viewChild(CreditNoteForm);
  private readonly api = inject(ApiClient);

  protected readonly noLine = noLine;
  protected readonly canOpenInvoice = computed(() => this.session.can('purchasing.supplier-invoice:read'));
  protected readonly kindText = computed(() => {
    const note = this.store.doc();
    return note === null ? '' : `${CREDIT_KIND[note.kind]}${note.reversalOfId === null ? '' : ' (phiếu đảo)'}`;
  });
  protected readonly paperNo = computed(() => {
    const note = this.store.doc();
    return note === null ? '' : paperNumber(note);
  });
  /** Hóa đơn gốc: để sửa bản nháp, và để biết các đơn mua của hàng này. */
  protected readonly source = relatedData<SupplierCreditNoteView, CreditedInvoice | null>(
    this.store.doc,
    [],
    null,
    ({ supplierInvoiceId }) => (this.canOpenInvoice() ? creditedInvoice(this.api, supplierInvoiceId) : of(null)),
  );
  protected readonly can = computed<MepLifecycleCan>(() => {
    const create = this.session.can('purchasing.supplier-credit-note:create');
    return {
      ...this.approvalCan(),
      edit:
        create &&
        this.store.doc()?.reversalOfId === null &&
        this.source.data() !== null &&
        this.session.can('purchasing.price:read'),
      submit: create,
      delete: create,
    };
  });
  protected readonly canReverse = computed(() => {
    const note = this.store.doc();
    return (
      note?.status === 'POSTED' &&
      note.reversalOfId === null &&
      note.reversedById === null &&
      this.session.can('purchasing.supplier-credit-note:create')
    );
  });
  protected readonly columns = computed(() => [
    ITEM,
    ...(this.store.doc()?.kind === 'RETURN' ? [QUANTITY] : []),
    ...AMOUNTS,
  ]);
  protected readonly lines = computed(() => shownLines(this.store.doc()?.lines ?? []));
  protected readonly related = computed(() => {
    const note = this.store.doc();
    const receipts = new Set(note?.lines.map(({ receiptLineId }) => receiptLineId));
    return note === null
      ? []
      : [
          ...relatedDocuments(
            'PURCHASE_ORDER',
            (this.source.data()?.invoice.lines ?? [])
              .filter(({ receiptLineId }) => receipts.has(receiptLineId))
              .map(({ purchaseOrderId }) => purchaseOrderId),
            this.session.can('purchasing.order:read'),
          ),
          ...relatedDocuments('SUPPLIER_INVOICE', [note.supplierInvoiceId], this.canOpenInvoice()),
        ];
  });

  constructor() {
    super();
    this.openDesk({
      type: 'SUPPLIER_CREDIT_NOTE',
      noun: 'chứng từ giảm công nợ',
      list: '/purchasing/credit-notes',
      history: (id) => this.store.history(id),
      approveQuestion: () => ({
        message:
          this.store.doc()?.reversalOfId == null
            ? 'Duyệt xong thì ghi giảm nợ phải trả nhà cung cấp theo hóa đơn điều chỉnh.'
            : 'Duyệt xong thì nợ phải trả nhà cung cấp trở lại như trước khi giảm.',
      }),
    });
  }

  protected reverse(): void {
    askReversal({
      notifier: this.notifier,
      router: this.router,
      store: this.store,
      ready: () => this.desk.ready(),
      noun: 'chứng từ giảm công nợ',
      path: '/purchasing/credit-notes',
      effect: 'Phiếu đảo ghi lại nợ phải trả mà chứng từ này đã giảm.',
    });
  }
}
