import { ChangeDetectionStrategy, Component, computed, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { ApiClient } from '@api/api-client';
import type { SupplierInvoiceView, SupplierInvoiceWriteRequest, VatCategory } from '@api/generated';
import { askReversal, DocumentDesk, DocumentPage } from '@core/approvals';
import { noLine, paymentsOf, relatedDocuments, shownLines } from '@core/documents';
import { UnsavedChanges } from '@core/forms';
import { relatedData } from '@core/state';
import { compare, subtract } from '@shared/decimal/decimal';
import { VAT_CATEGORY } from '@shared/document';
import { formatQuantity, formatVnd } from '@shared/format';
import {
  MepDate,
  MepDocumentFrame,
  MepDocumentLink,
  MepLifecycleCan,
  MepLineColumn,
  MepLineGrid,
  MepMoney,
  MepRef,
  MepRelatedDocument,
  MepRelatedDocuments,
} from '@ui';
import { catchError, EMPTY, forkJoin, map, of } from 'rxjs';
import { INVOICE_KIND, paperNumber } from '../common/names';
import { InvoiceForm } from './invoice-form';
import { InvoiceStore, priceTolerance } from './invoice.store';
import { needsExtraLevel } from './price-variance';

const AMOUNTS: readonly MepLineColumn[] = [
  { field: 'amount', header: 'Tiền, chưa thuế', kind: 'decimal', decimal: 'money' },
  { field: 'vatText', header: 'Thuế', kind: 'text', maxLength: 100 },
  { field: 'vatAmount', header: 'Tiền thuế', kind: 'decimal', decimal: 'money' },
];
/** Tiền hóa đơn trừ giá trị lúc nhập kho; duyệt xong thì phần này sửa giá trị hàng tồn và giá vốn. */
const GAP: MepLineColumn = {
  field: 'gap',
  header: 'Lệch so với lúc nhận',
  kind: 'display',
  numeric: true,
  text: (line) =>
    typeof line['amount'] === 'string' && typeof line['provisionalAmount'] === 'string'
      ? formatVnd(subtract(line['amount'], line['provisionalAmount']))
      : '—',
};
const GOODS_COLUMNS: readonly MepLineColumn[] = [
  { field: 'receivedOn', header: 'Ngày nhận', kind: 'date' },
  { field: 'purchaseOrderId', header: 'Đơn mua', kind: 'ref', refKind: 'DOCUMENT', show: 'code' },
  { field: 'itemId', header: 'Mặt hàng', kind: 'ref', refKind: 'ITEM' },
  { field: 'quantity', header: 'Số lượng', kind: 'decimal', decimal: 'quantity' },
  { field: 'unitPrice', header: 'Đơn giá', kind: 'decimal', decimal: 'unitPrice' },
];
const SERVICE_COLUMNS: readonly MepLineColumn[] = [
  { field: 'description', header: 'Diễn giải', kind: 'text', maxLength: 500 },
  { field: 'purposeText', header: 'Tính vào', kind: 'text', maxLength: 50 },
  { field: 'expenseAccount', header: 'Tài khoản', kind: 'text', maxLength: 20 },
  { field: 'expenseOrgUnitId', header: 'Đơn vị chịu', kind: 'ref', refKind: 'ORG_UNIT', show: 'name' },
];
const ASSET_COLUMNS: readonly MepLineColumn[] = [
  { field: 'assetName', header: 'Tài sản', kind: 'text', maxLength: 200 },
  { field: 'assetOrgUnitId', header: 'Bộ phận sử dụng', kind: 'ref', refKind: 'ORG_UNIT', show: 'name' },
  { field: 'accounts', header: 'Nguyên giá, hao mòn, chi phí', kind: 'text', maxLength: 70 },
  { field: 'inServiceDate', header: 'Đưa vào sử dụng', kind: 'date' },
  { field: 'months', header: 'Số tháng', kind: 'text', maxLength: 5 },
];
const SHARE_COLUMNS: readonly MepLineColumn[] = [
  { field: 'description', header: 'Chi phí', kind: 'text', maxLength: 500 },
  { field: 'receivedOn', header: 'Ngày nhận', kind: 'date' },
  { field: 'purchaseOrderId', header: 'Đơn mua', kind: 'ref', refKind: 'DOCUMENT', show: 'code' },
  { field: 'itemId', header: 'Mặt hàng', kind: 'ref', refKind: 'ITEM' },
  { field: 'amount', header: 'Phần gánh', kind: 'decimal', decimal: 'money' },
];

/** Trang của một hóa đơn mua: xem, sửa bản nháp, duyệt, lập giảm công nợ, lập phiếu đảo. */
@Component({
  selector: 'mep-invoice-page',
  imports: [
    InvoiceForm,
    MepDate,
    MepDocumentFrame,
    MepDocumentLink,
    MepLineGrid,
    MepMoney,
    MepRef,
    MepRelatedDocuments,
    RouterLink,
  ],
  providers: [InvoiceStore, DocumentDesk, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-frame
      noun="Hóa đơn mua"
      listLink="/purchasing/invoices"
      [store]="store"
      [desk]="desk"
      [can]="can()"
      [editing]="editing()"
      (edit)="startEditing()"
    >
      <ng-container actions>
        @if (canPay()) {
          <a class="mep-button" routerLink="/finance/payments/new" [queryParams]="payment()">Lập phiếu chi</a>
        }
        @if (canCredit()) {
          <a
            class="mep-button mep-button-secondary"
            routerLink="/purchasing/credit-notes/new"
            [queryParams]="{ supplierInvoiceId: id() }"
            >Lập giảm công nợ</a
          >
        }
        @if (canReverse()) {
          <button type="button" class="mep-button mep-button-secondary" [disabled]="!desk.ready()" (click)="reverse()">
            Lập phiếu đảo
          </button>
        }
      </ng-container>
      @if (store.doc(); as invoice) {
        @if (editing()) {
          <mep-supplier-invoice-form
            [kind]="invoice.kind"
            [invoice]="invoice"
            [busy]="store.saving()"
            [error]="store.error()"
            (submitted)="save($event)"
            (cancelled)="stopEditing()"
          />
        } @else {
          @if (varianceText(); as text) {
            <p class="mep-note" data-testid="invoice-variance">{{ text }}</p>
          }
          @for (warning of invoice.warnings; track warning) {
            <p class="mep-note">{{ warning }}</p>
          }
          @if (invoice.status === 'APPROVED') {
            <p class="mep-form-hint" role="status">
              Đã duyệt, đang chờ ghi sổ. Ghi sổ xong mới lập được phiếu đảo hoặc giảm công nợ.
            </p>
          }
          <dl class="mep-facts">
            <div>
              <dt>Nhà cung cấp</dt>
              <dd><mep-ref kind="SUPPLIER" [id]="invoice.supplierId" /></dd>
            </div>
            <div>
              <dt>Loại</dt>
              <dd>{{ kindText() }}</dd>
            </div>
            <div>
              <dt>Hóa đơn của nhà cung cấp</dt>
              <dd>{{ paperNo() }}, ngày <mep-date [value]="invoice.invoiceDate" /></dd>
            </div>
            <div>
              <dt>Hạn thanh toán</dt>
              <dd><mep-date [value]="invoice.dueDate" /></dd>
            </div>
            <div>
              <dt>Ngày chứng từ</dt>
              <dd><mep-date [value]="invoice.docDate" /></dd>
            </div>
            <div>
              <dt>Đơn vị</dt>
              <dd><mep-ref kind="ORG_UNIT" [id]="invoice.orgUnitId" /></dd>
            </div>
            @if (invoice.reversalOfId !== null) {
              <div>
                <dt>Đảo của</dt>
                <dd><mep-document-link type="SUPPLIER_INVOICE" [id]="invoice.reversalOfId" /></dd>
              </div>
            }
            @if (invoice.reversedById !== null) {
              <div>
                <dt>Phiếu đảo</dt>
                <dd><mep-document-link type="SUPPLIER_INVOICE" [id]="invoice.reversedById" /></dd>
              </div>
            }
            <div>
              <dt>Diễn giải</dt>
              <dd>{{ invoice.description }}</dd>
            </div>
          </dl>
          <h2>{{ content().title }}</h2>
          <mep-line-grid
            [label]="content().title"
            [lines]="content().lines"
            [columns]="content().columns"
            [createLine]="noLine"
            [readonly]="true"
          />
          @if (shares(); as lines) {
            <h2>Chia chi phí mua hàng</h2>
            <mep-line-grid
              label="Chia chi phí mua hàng"
              [lines]="lines"
              [columns]="shareColumns"
              [createLine]="noLine"
              [readonly]="true"
            />
          }
          @if (invoice.totalAmount !== null) {
            <dl class="mep-totals">
              <div>
                <dt>Tiền trước thuế</dt>
                <dd><mep-money [value]="invoice.amount" /></dd>
              </div>
              <div>
                <dt>Thuế giá trị gia tăng</dt>
                <dd><mep-money [value]="invoice.vatAmount" /></dd>
              </div>
              <div>
                <dt>Tổng cộng</dt>
                <dd data-testid="invoice-total"><mep-money [value]="invoice.totalAmount" /></dd>
              </div>
            </dl>
          } @else {
            <p class="mep-form-hint">Bạn không có quyền xem giá mua.</p>
          }
          @if (related.failed()) {
            <p class="mep-note" role="alert">
              Chưa tải được chứng từ liên quan.
              <button type="button" class="mep-link-button" (click)="related.reload()">Thử lại</button>
            </p>
          }
          <mep-related-documents [documents]="related.data()" />
        }
      }
    </mep-document-frame>
  `,
})
export class InvoicePage extends DocumentPage<SupplierInvoiceView, SupplierInvoiceWriteRequest, 'reverse'> {
  protected readonly store = inject(InvoiceStore);
  protected readonly form = viewChild(InvoiceForm);

  private readonly api = inject(ApiClient);
  protected readonly noLine = noLine;
  protected readonly shareColumns = SHARE_COLUMNS;
  private readonly tolerance = signal<string | null>(null);

  protected readonly kindText = computed(() => {
    const invoice = this.store.doc();
    return invoice === null
      ? ''
      : `${INVOICE_KIND[invoice.kind]}${invoice.reversalOfId === null ? '' : ' (phiếu đảo)'}`;
  });
  protected readonly paperNo = computed(() => {
    const invoice = this.store.doc();
    return invoice === null ? '' : paperNumber(invoice);
  });
  protected readonly can = computed<MepLifecycleCan>(() => {
    const create = this.session.can('purchasing.supplier-invoice:create');
    const reversal = this.store.doc()?.reversalOfId !== null;
    return {
      ...this.approvalCan(),
      // Không thấy giá mà sửa thì ghi đè giá đã có bằng ô trống; phiếu đảo không sửa được.
      edit: create && !reversal && this.session.can('purchasing.price:read'),
      submit: create,
      delete: create,
    };
  });
  /** Đã ghi sổ, không phải phiếu đảo và chưa có phiếu đảo nào. */
  private readonly standing = computed(() => {
    const invoice = this.store.doc();
    return invoice?.status === 'POSTED' && invoice.reversalOfId === null && invoice.reversedById === null;
  });
  protected readonly canReverse = computed(
    () => this.standing() && this.session.can('purchasing.supplier-invoice:create'),
  );
  protected readonly canCredit = computed(
    () =>
      this.standing() &&
      this.store.doc()?.kind === 'GOODS' &&
      this.session.can('purchasing.supplier-credit-note:create') &&
      this.session.can('purchasing.price:read'),
  );
  protected readonly canPay = computed(() => this.standing() && this.session.can('finance.payment:create'));
  /** Phiếu chi mở ra với nhà cung cấp và hóa đơn này đã chọn. */
  protected readonly payment = computed(() => ({
    kind: 'SUPPLIER',
    supplierId: this.store.doc()?.supplierId,
    settleDocId: this.id(),
  }));
  /** Lúc gửi duyệt lõi mới quyết; bản nháp thì báo trước theo dung sai hiện tại. */
  protected readonly varianceText = computed(() => {
    const invoice = this.store.doc();
    if (invoice === null || invoice.reversalOfId !== null) {
      return null;
    }
    if (invoice.status === 'DRAFT') {
      return needsExtraLevel(invoice.lines, this.tolerance())
        ? 'Có đơn giá lệch quá dung sai so với đơn mua: gửi duyệt thì cần thêm một cấp duyệt.'
        : null;
    }
    return invoice.priceVariance
      ? 'Có đơn giá lệch quá dung sai so với đơn mua, nên hóa đơn có thêm một cấp duyệt.'
      : null;
  });

  protected readonly content = computed(() => {
    const invoice = this.store.doc();
    // Có thuế suất thì chỉ cần con số; không chịu thuế, không kê khai thì phải nói tên.
    const vatText = (line: { vatCategory: VatCategory; vatRate: string }) =>
      compare(line.vatRate, '0') > 0 ? `${formatQuantity(line.vatRate)}%` : VAT_CATEGORY[line.vatCategory];
    switch (invoice?.kind) {
      case 'SERVICE':
        return {
          title: 'Dịch vụ',
          columns: [...SERVICE_COLUMNS, ...AMOUNTS],
          lines: shownLines(
            invoice.serviceLines.map((line) => ({
              ...line,
              purposeText: line.purpose === 'LANDED_COST' ? 'Giá trị hàng đã nhận' : 'Chi phí của đơn vị',
              vatText: vatText(line),
            })),
          ),
        };
      case 'ASSET':
        return {
          title: 'Tài sản',
          columns: [...ASSET_COLUMNS, ...AMOUNTS],
          lines: shownLines(
            invoice.assetLines.map((line) => ({
              ...line,
              accounts: [line.assetAccount, line.accumulatedAccount, line.expenseAccount].join(', '),
              months: String(line.usefulLifeMonths),
              vatText: vatText(line),
            })),
          ),
        };
      default: {
        const lines = invoice?.lines ?? [];
        const differs = lines.some(
          ({ amount, provisionalAmount }) =>
            amount !== null && provisionalAmount !== null && compare(amount, provisionalAmount) !== 0,
        );
        return {
          title: 'Hàng hóa',
          columns: [...GOODS_COLUMNS, ...AMOUNTS, ...(differs ? [GAP] : [])],
          lines: shownLines(lines.map((line) => ({ ...line, vatText: vatText(line), gap: null }))),
        };
      }
    }
  });
  /** Phần chi phí mua hàng mỗi lần nhận gánh; `null` khi hóa đơn không có dòng nào như vậy. */
  protected readonly shares = computed(() => {
    const parts = (this.store.doc()?.serviceLines ?? []).flatMap(({ description, allocations }) =>
      allocations.map((part) => ({ ...part, description })),
    );
    return parts.length === 0 ? null : shownLines(parts);
  });

  /** Theo chiều đi của hàng: đơn mua, phiếu nhập, giảm công nợ, phiếu chi. */
  protected readonly related = relatedData<SupplierInvoiceView, readonly MepRelatedDocument[]>(
    this.store.doc,
    ['pur.supplier_credit_note', 'fin.payment'],
    [],
    ({ id, kind, status, lines, serviceLines }) => {
      const receipts = [...lines, ...serviceLines.flatMap(({ allocations }) => allocations)];
      const sources = [
        ...relatedDocuments(
          'PURCHASE_ORDER',
          receipts.map(({ purchaseOrderId }) => purchaseOrderId),
          this.session.can('purchasing.order:read'),
        ),
        ...relatedDocuments(
          'STOCK_RECEIPT',
          receipts.map(({ stockMoveId }) => stockMoveId),
          this.session.can('inventory.stock-move:read'),
        ),
      ];
      const posted = status === 'POSTED';
      return forkJoin([
        posted && kind === 'GOODS' && this.session.can('purchasing.supplier-credit-note:read')
          ? this.store.creditNotes(id)
          : of([]),
        posted && this.session.can('finance.payment:read') ? paymentsOf(this.api, id) : of([]),
      ]).pipe(map((later) => [...sources, ...later.flat()]));
    },
  );

  constructor() {
    super();
    this.openDesk({
      type: 'SUPPLIER_INVOICE',
      noun: 'hóa đơn mua',
      list: '/purchasing/invoices',
      history: (id) => this.store.history(id),
      approveQuestion: () => ({ message: this.effectText() }),
    });
    priceTolerance(this.api)
      .pipe(
        catchError(() => EMPTY),
        takeUntilDestroyed(),
      )
      .subscribe((value) => this.tolerance.set(value));
  }

  protected reverse(): void {
    askReversal({
      notifier: this.notifier,
      router: this.router,
      store: this.store,
      ready: () => this.desk.ready(),
      noun: 'hóa đơn mua',
      path: '/purchasing/invoices',
      effect: 'Phiếu đảo hoàn lại công nợ và giá trị hàng mà hóa đơn này đã ghi.',
    });
  }

  private effectText(): string {
    const invoice = this.store.doc();
    if (invoice?.reversalOfId != null) {
      return 'Duyệt xong thì công nợ và giá trị hàng của hóa đơn gốc được hoàn lại.';
    }
    return invoice?.kind === 'ASSET'
      ? 'Duyệt xong thì ghi nợ phải trả nhà cung cấp và mỗi tài sản có một thẻ.'
      : 'Duyệt xong thì ghi nợ phải trả nhà cung cấp theo hóa đơn.';
  }
}
