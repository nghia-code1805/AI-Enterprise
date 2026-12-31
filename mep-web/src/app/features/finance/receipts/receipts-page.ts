import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { optionsOf } from '@shared/records';
import { MepColumn, MepDocumentList, MepLookup, MepPageHeader, MepSelect } from '@ui';
import { CashAccounts } from '../common/cash-accounts';
import { RECEIPT_KIND } from '../common/names';
import { ReceiptListStore, ReceiptRow } from './receipt.store';

type Row = ReceiptRow & { cashText: string };

/** Danh sách phiếu thu. */
@Component({
  selector: 'mep-receipts-page',
  imports: [FormsModule, MepDocumentList, MepLookup, MepPageHeader, MepSelect, RouterLink],
  providers: [ReceiptListStore, CashAccounts],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Phiếu thu">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập phiếu thu</a>
      }
    </mep-page-header>
    <mep-document-list
      #list
      label="Phiếu thu"
      placeholder="Tìm số phiếu, diễn giải"
      dateLabel="Ngày chứng từ"
      emptyText="Chưa có phiếu thu nào trong khoảng ngày này."
      [store]="shown"
      [columns]="columns"
      [rowLink]="linkOf"
    >
      <mep-select
        ariaLabel="Loại phiếu thu"
        emptyLabel="Mọi loại"
        [options]="kinds"
        [ngModel]="store.filter().kind ?? null"
        (ngModelChange)="list.set('kind', $event)"
      />
      <mep-select
        ariaLabel="Quỹ"
        emptyLabel="Mọi quỹ"
        [options]="accounts.everyOption()"
        [ngModel]="store.filter().cashAccountId ?? null"
        (ngModelChange)="list.set('cashAccountId', $event)"
      />
      <mep-lookup
        class="mep-receipts-customer"
        ariaLabel="Khách hàng"
        placeholder="Mọi khách hàng"
        [compact]="true"
        [search]="lookups.customers"
        [resolve]="resolveCustomer"
        [ngModel]="store.filter().customerId ?? null"
        (ngModelChange)="list.set('customerId', $event)"
      />
    </mep-document-list>
  `,
  styles: `
    .mep-receipts-customer {
      flex: 0 1 18rem;
    }
  `,
})
export class ReceiptsPage {
  protected readonly store = inject(ReceiptListStore);
  protected readonly accounts = inject(CashAccounts);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly kinds = optionsOf(RECEIPT_KIND);
  protected readonly resolveCustomer = this.lookups.resolve('CUSTOMER');
  /** Danh sách với tên quỹ: lõi trả id quỹ, tên lấy từ danh sách quỹ đã tải. */
  protected readonly shown = {
    ...this.store,
    items: computed<readonly Row[]>(() =>
      this.store.items().map((row) => ({ ...row, cashText: this.accounts.nameOf(row.cashAccountId) })),
    ),
  };
  protected readonly columns: readonly MepColumn<Row>[] = [
    { field: 'docNo', header: 'Số', sortable: true, emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'payerName', header: 'Người nộp' },
    { field: 'kindText', header: 'Loại' },
    { field: 'cashText', header: 'Quỹ' },
    { field: 'description', header: 'Diễn giải' },
    { field: 'amount', header: 'Số tiền', type: 'money' },
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ];
  protected readonly linkOf = (row: Row): string => `/finance/receipts/${row.id}`;
  protected readonly canCreate = computed(
    () => this.session.can('finance.receipt:create') || this.session.can('finance.bank-receipt:create'),
  );

  constructor() {
    this.store.load();
  }
}
