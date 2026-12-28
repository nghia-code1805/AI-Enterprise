import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import type { CustomerSupplierLinkView } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { MepColumn, MepDataTable, MepPageHeader, MepSelect } from '@ui';
import { LinkSuggestions } from './link-suggestions';
import { isLinkStatus, LINK_STATUS, LINK_STATUS_OPTIONS, PartnerLinkListStore } from './partner-link.store';

/** Liên kết bù trừ: trên là các cặp được gợi ý (cho người lập đề nghị), dưới là các liên kết đã lập. */
@Component({
  selector: 'mep-partner-links-page',
  imports: [FormsModule, LinkSuggestions, MepDataTable, MepPageHeader, MepSelect],
  providers: [PartnerLinkListStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Liên kết bù trừ">
      <p>
        Nối một khách hàng với một nhà cung cấp là cùng một công ty, để kế toán bù trừ khoản phải thu với khoản phải
        trả.
      </p>
    </mep-page-header>
    @if (canPropose()) {
      <mep-link-suggestions (proposed)="store.reload()" />
      <h2>Các liên kết</h2>
    }
    <p class="mep-status-filter">
      <mep-select
        ariaLabel="Trạng thái"
        emptyLabel="Mọi trạng thái"
        [options]="statuses"
        [ngModel]="store.filter().status ?? null"
        (ngModelChange)="setStatus($event)"
      />
    </p>
    <mep-data-table
      label="Các liên kết bù trừ"
      emptyText="Chưa có liên kết nào."
      [columns]="columns"
      [rows]="store.items()"
      [totalItems]="store.totalItems()"
      [page]="store.page()"
      [size]="store.size()"
      [sort]="store.sort()"
      [loading]="store.loading()"
      [rowLink]="linkOf"
      [filtered]="store.filter().status !== undefined"
      [error]="store.error()?.detail ?? null"
      (pageChange)="store.setPage($event.page, $event.size)"
      (sortChange)="store.setSort($event)"
      (retry)="store.reload()"
      (clearFilter)="store.setFilter({})"
    />
  `,
  styles: `
    .mep-status-filter {
      max-width: 16rem;
    }
  `,
})
export class PartnerLinksPage implements TracksUnsavedChanges {
  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(PartnerLinkListStore);
  private readonly session = inject(SessionStore);

  protected readonly statuses = LINK_STATUS_OPTIONS;
  protected readonly canPropose = computed(() => this.session.can('masterdata.customer-supplier-link:create'));
  protected readonly columns: readonly MepColumn<CustomerSupplierLinkView>[] = [
    { field: 'taxCode', header: 'Mã số thuế', sortable: true },
    { field: 'customerId', header: 'Khách hàng', type: 'ref', refKind: 'CUSTOMER' },
    { field: 'supplierId', header: 'Nhà cung cấp', type: 'ref', refKind: 'SUPPLIER' },
    { field: 'effectiveFrom', header: 'Từ ngày', type: 'date', sortable: true },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: LINK_STATUS },
  ];
  protected readonly linkOf = (row: CustomerSupplierLinkView): string => `/masterdata/partner-links/${row.id}`;

  constructor() {
    this.store.load();
  }

  protected setStatus(value: string | null): void {
    this.store.setFilter(isLinkStatus(value) ? { status: value } : {});
  }
}
