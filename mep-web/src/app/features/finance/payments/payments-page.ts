import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { optionsOf } from '@shared/records';
import { MepColumn, MepDocumentList, MepLookup, MepPageHeader, MepSelect } from '@ui';
import { CashAccounts } from '../common/cash-accounts';
import { PAYMENT_KIND } from '../common/names';
import { PaymentListStore, PaymentRow } from './payment.store';

type Row = PaymentRow & { cashText: string };

/** Danh sách phiếu chi. */
@Component({
  selector: 'mep-payments-page',
  imports: [FormsModule, MepDocumentList, MepLookup, MepPageHeader, MepSelect, RouterLink],
  providers: [PaymentListStore, CashAccounts],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Phiếu chi">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập phiếu chi</a>
      }
    </mep-page-header>
    <mep-document-list
      #list
      label="Phiếu chi"
      placeholder="Tìm số phiếu, diễn giải"
      dateLabel="Ngày chứng từ"
      emptyText="Chưa có phiếu chi nào trong khoảng ngày này."
      [store]="shown"
      [columns]="columns"
      [rowLink]="linkOf"
    >
      <mep-select
        ariaLabel="Loại phiếu chi"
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
        class="mep-payments-supplier"
        ariaLabel="Nhà cung cấp"
        placeholder="Mọi nhà cung cấp"
        [compact]="true"
        [search]="lookups.suppliers"
        [resolve]="resolveSupplier"
        [ngModel]="store.filter().supplierId ?? null"
        (ngModelChange)="list.set('supplierId', $event)"
      />
    </mep-document-list>
  `,
  styles: `
    .mep-payments-supplier {
      flex: 0 1 18rem;
    }
  `,
})
export class PaymentsPage {
  protected readonly store = inject(PaymentListStore);
  protected readonly accounts = inject(CashAccounts);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly kinds = optionsOf(PAYMENT_KIND);
  protected readonly resolveSupplier = this.lookups.resolve('SUPPLIER');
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
    { field: 'payeeName', header: 'Người nhận' },
    { field: 'kindText', header: 'Loại' },
    { field: 'cashText', header: 'Quỹ' },
    { field: 'description', header: 'Diễn giải' },
    { field: 'amount', header: 'Số tiền', type: 'money' },
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ];
  protected readonly linkOf = (row: Row): string => `/finance/payments/${row.id}`;
  protected readonly canCreate = computed(() => this.session.can('finance.payment:create'));

  constructor() {
    this.store.load();
  }
}
