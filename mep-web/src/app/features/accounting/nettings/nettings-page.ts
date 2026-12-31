import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDocumentList, MepLookup, MepPageHeader } from '@ui';
import { NettingListStore, NettingRow } from './netting.store';

/** Danh sách chứng từ bù trừ công nợ. */
@Component({
  selector: 'mep-nettings-page',
  imports: [FormsModule, MepDocumentList, MepLookup, MepPageHeader, RouterLink],
  providers: [NettingListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Bù trừ công nợ">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập chứng từ bù trừ</a>
      }
      <p>Dùng khi một công ty vừa là khách hàng vừa là nhà cung cấp: trừ khoản phải thu vào khoản phải trả.</p>
    </mep-page-header>
    <mep-document-list
      #list
      label="Chứng từ bù trừ"
      placeholder="Tìm số chứng từ, diễn giải"
      dateLabel="Ngày chứng từ"
      emptyText="Chưa có chứng từ bù trừ nào trong khoảng ngày này."
      [store]="store"
      [columns]="columns"
      [rowLink]="linkOf"
    >
      <mep-lookup
        class="mep-netting-filter"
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
    .mep-netting-filter {
      flex: 0 1 18rem;
    }
  `,
})
export class NettingsPage {
  protected readonly store = inject(NettingListStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly resolveCustomer = this.lookups.resolve('CUSTOMER');
  protected readonly columns: readonly MepColumn<NettingRow>[] = [
    { field: 'docNo', header: 'Số', sortable: true, emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'customerId', header: 'Khách hàng', type: 'ref', refKind: 'CUSTOMER' },
    { field: 'supplierId', header: 'Nhà cung cấp', type: 'ref', refKind: 'SUPPLIER' },
    { field: 'description', header: 'Diễn giải' },
    { field: 'kindText', header: 'Ghi chú' },
    { field: 'amount', header: 'Số bù trừ', type: 'money' },
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ];
  protected readonly linkOf = ({ id }: NettingRow): string => `/accounting/nettings/${id}`;
  protected readonly canCreate = computed(() => this.session.can('accounting.netting:create'));

  constructor() {
    this.store.load();
  }
}
