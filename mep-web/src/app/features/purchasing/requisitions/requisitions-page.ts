import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { RequisitionSummaryView } from '@api/generated';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDocumentList, MepLookup, MepPageHeader, MepSelect } from '@ui';
import { RequisitionListStore } from './requisition.store';

/** Danh sách đề nghị mua. */
@Component({
  selector: 'mep-requisitions-page',
  imports: [FormsModule, RouterLink, MepDocumentList, MepLookup, MepPageHeader, MepSelect],
  providers: [RequisitionListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Đề nghị mua">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập đề nghị mua</a>
      }
    </mep-page-header>
    <mep-document-list
      #list
      label="Đề nghị mua"
      placeholder="Tìm số đề nghị, diễn giải"
      dateLabel="Ngày đề nghị"
      emptyText="Chưa có đề nghị mua nào trong khoảng ngày này."
      [store]="store"
      [columns]="columns"
      [rowLink]="linkOf"
    >
      <mep-select
        ariaLabel="Đã thành đơn mua chưa"
        emptyLabel="Đã và chưa thành đơn"
        [options]="[{ value: 'true', label: 'Chờ lập đơn mua' }]"
        [ngModel]="store.filter().awaitingOrder ?? null"
        (ngModelChange)="list.set('awaitingOrder', $event)"
      />
      <mep-lookup
        class="mep-requisitions-unit"
        ariaLabel="Bộ phận"
        placeholder="Mọi bộ phận"
        [compact]="true"
        [search]="lookups.orgUnits"
        [resolve]="resolveOrgUnit"
        [ngModel]="store.filter().orgUnitId ?? null"
        (ngModelChange)="list.set('orgUnitId', $event)"
      />
    </mep-document-list>
  `,
  styles: `
    .mep-requisitions-unit {
      flex: 0 1 16rem;
    }
  `,
})
export class RequisitionsPage {
  protected readonly store = inject(RequisitionListStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly canCreate = computed(() => this.session.can('purchasing.requisition:create'));
  protected readonly columns: readonly MepColumn<RequisitionSummaryView>[] = [
    { field: 'docNo', header: 'Số', sortable: true, emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'orgUnitId', header: 'Bộ phận', type: 'ref', refKind: 'ORG_UNIT' },
    { field: 'description', header: 'Diễn giải' },
    { field: 'purchaseOrderId', header: 'Đơn mua', type: 'ref', refKind: 'DOCUMENT' },
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ];
  protected readonly linkOf = (row: RequisitionSummaryView): string => `/purchasing/requisitions/${row.id}`;

  constructor() {
    this.store.load();
  }
}
