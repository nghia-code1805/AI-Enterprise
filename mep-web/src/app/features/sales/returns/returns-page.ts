import { optionsOf } from '@shared/records';
import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDocumentList, MepLookup, MepPageHeader, MepSelect } from '@ui';
import { ISSUE_FILTER, ISSUE_STATE } from '../common/einvoice';
import { RETURN_KIND } from '../common/names';
import { ReturnListStore, ReturnRow } from './return.store';

/** Danh sách hàng bán bị trả lại và giảm giá. */
@Component({
  selector: 'mep-returns-page',
  imports: [FormsModule, MepDocumentList, MepLookup, MepPageHeader, MepSelect, RouterLink],
  providers: [ReturnListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Hàng trả lại, giảm giá">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập trả lại, giảm giá</a>
      }
    </mep-page-header>
    <mep-document-list
      #list
      label="Hàng trả lại, giảm giá"
      placeholder="Tìm số chứng từ, lý do"
      dateLabel="Ngày chứng từ"
      emptyText="Chưa có hàng trả lại, giảm giá nào trong khoảng ngày này."
      [store]="store"
      [columns]="columns"
      [rowLink]="linkOf"
    >
      <mep-select
        ariaLabel="Phát hành"
        emptyLabel="Mọi tình trạng phát hành"
        [options]="issues"
        [ngModel]="store.filter().einvoiceStatus ?? null"
        (ngModelChange)="list.set('einvoiceStatus', $event)"
      />
      <mep-select
        ariaLabel="Loại"
        emptyLabel="Mọi loại"
        [options]="kinds"
        [ngModel]="store.filter().kind ?? null"
        (ngModelChange)="list.set('kind', $event)"
      />
      <mep-lookup
        class="mep-returns-customer"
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
    .mep-returns-customer {
      flex: 0 1 18rem;
    }
  `,
})
export class ReturnsPage {
  protected readonly store = inject(ReturnListStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly kinds = optionsOf(RETURN_KIND);
  protected readonly issues = ISSUE_FILTER;
  protected readonly resolveCustomer = this.lookups.resolve('CUSTOMER');
  /** Lập phải đọc được hóa đơn gốc. */
  protected readonly canCreate = computed(
    () => this.session.can('sales.return:create') && this.session.can('sales.invoice:read'),
  );
  protected readonly columns: readonly MepColumn<ReturnRow>[] = [
    { field: 'docNo', header: 'Số', sortable: true, emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'customerId', header: 'Khách hàng', type: 'ref', refKind: 'CUSTOMER' },
    { field: 'kindText', header: 'Loại' },
    { field: 'totalAmount', header: 'Tổng tiền', type: 'money' },
    { field: 'paperNo', header: 'Hóa đơn điều chỉnh' },
    { field: 'issue', header: 'Phát hành', type: 'tag', tags: ISSUE_STATE },
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ];
  protected readonly linkOf = (row: ReturnRow): string => `/sales/returns/${row.id}`;

  constructor() {
    this.store.load();
  }
}
