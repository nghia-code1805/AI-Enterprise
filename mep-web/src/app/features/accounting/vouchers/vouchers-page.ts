import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDocumentList, MepLookup, MepPageHeader } from '@ui';
import { VoucherListStore, VoucherRow } from './voucher.store';

/** Danh sách phiếu kế toán. */
@Component({
  selector: 'mep-vouchers-page',
  imports: [FormsModule, MepDocumentList, MepLookup, MepPageHeader, RouterLink],
  providers: [VoucherListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Phiếu kế toán">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập phiếu kế toán</a>
      }
    </mep-page-header>
    <mep-document-list
      #list
      label="Phiếu kế toán"
      placeholder="Tìm số phiếu, diễn giải"
      dateLabel="Ngày chứng từ"
      emptyText="Chưa có phiếu kế toán nào trong khoảng ngày này."
      [store]="store"
      [columns]="columns"
      [rowLink]="linkOf"
    >
      <mep-lookup
        class="mep-voucher-filter"
        ariaLabel="Tài khoản"
        placeholder="Mọi tài khoản"
        [compact]="true"
        [search]="accounts"
        [resolve]="lookups.resolveAccount"
        [ngModel]="store.filter().accountCode ?? null"
        (ngModelChange)="list.set('accountCode', $event)"
      />
      <mep-lookup
        class="mep-voucher-filter"
        ariaLabel="Đơn vị"
        placeholder="Mọi đơn vị"
        [compact]="true"
        [search]="lookups.orgUnits"
        [resolve]="resolveOrgUnit"
        [ngModel]="store.filter().orgUnitId ?? null"
        (ngModelChange)="list.set('orgUnitId', $event)"
      />
    </mep-document-list>
  `,
  styles: `
    .mep-voucher-filter {
      flex: 0 1 15rem;
    }
  `,
})
export class VouchersPage {
  protected readonly store = inject(VoucherListStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly accounts = this.lookups.accounts();
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly columns: readonly MepColumn<VoucherRow>[] = [
    { field: 'docNo', header: 'Số', sortable: true, emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'description', header: 'Diễn giải' },
    { field: 'orgUnitId', header: 'Đơn vị', type: 'ref', refKind: 'ORG_UNIT' },
    { field: 'kindText', header: 'Ghi chú' },
    { field: 'totalDebit', header: 'Tổng Nợ', type: 'money' },
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ];
  protected readonly linkOf = ({ id }: VoucherRow): string => `/accounting/journal-vouchers/${id}`;
  protected readonly canCreate = computed(() => this.session.can('accounting.journal:create'));

  constructor() {
    this.store.load();
  }
}
