import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { StockMoveSummaryView } from '@api/generated';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDocumentList, MepLookup, MepOption, MepPageHeader, MepSelect } from '@ui';
import { MOVE_TYPE_TAGS, MOVE_TYPES } from './move-types';
import { MoveListStore } from './move.store';

/** Danh sách phiếu nhập, xuất, chuyển kho trong một khoảng ngày. */
@Component({
  selector: 'mep-moves-page',
  imports: [FormsModule, RouterLink, MepDocumentList, MepLookup, MepPageHeader, MepSelect],
  providers: [MoveListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Phiếu kho">
      @if (canCreate()) {
        <ng-container ngProjectAs="[actions]">
          <a class="mep-button" routerLink="/inventory/work">Lập từ đơn đang chờ</a>
          <a class="mep-button mep-button-secondary" routerLink="new">Lập phiếu chuyển kho</a>
          @if (canUseAccounts()) {
            <a class="mep-button mep-button-secondary" routerLink="new" [queryParams]="{ moveType: 'OVERHEAD' }"
              >Lập phiếu xuất dùng chung</a
            >
          }
        </ng-container>
      }
    </mep-page-header>
    <mep-document-list
      #list
      label="Phiếu kho"
      placeholder="Tìm số phiếu, ghi chú"
      dateLabel="Ngày phiếu"
      emptyText="Chưa có phiếu kho nào trong khoảng ngày này."
      [store]="store"
      [columns]="columns"
      [rowLink]="linkOf"
    >
      <mep-select
        ariaLabel="Loại phiếu"
        emptyLabel="Mọi loại phiếu"
        [options]="types"
        [ngModel]="store.filter().moveType ?? null"
        (ngModelChange)="list.set('moveType', $event)"
      />
      <mep-lookup
        class="mep-moves-warehouse"
        ariaLabel="Kho"
        placeholder="Mọi kho"
        [compact]="true"
        [search]="lookups.warehouses"
        [resolve]="resolveWarehouse"
        [ngModel]="store.filter().warehouseId ?? null"
        (ngModelChange)="list.set('warehouseId', $event)"
      />
    </mep-document-list>
  `,
  styles: `
    .mep-moves-warehouse {
      flex: 0 1 16rem;
    }
  `,
})
export class MovesPage {
  protected readonly store = inject(MoveListStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly resolveWarehouse = this.lookups.resolve('WAREHOUSE');
  protected readonly canCreate = computed(() => this.session.can('inventory.stock-move:create'));
  /** Phiếu xuất dùng chung phải chọn tài khoản chi phí. */
  protected readonly canUseAccounts = computed(() => this.session.can('accounting.account:read'));
  protected readonly types: readonly MepOption[] = Object.entries(MOVE_TYPES).map(([value, label]) => ({
    value,
    label,
  }));
  protected readonly columns: readonly MepColumn<StockMoveSummaryView>[] = [
    { field: 'docNo', header: 'Số', sortable: true, emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'moveType', header: 'Loại', type: 'tag', tags: MOVE_TYPE_TAGS },
    { field: 'summary', header: 'Nội dung' },
    { field: 'partnerId', header: 'Đối tác', type: 'ref', refKind: (row) => row.partnerType },
    { field: 'warehouseId', header: 'Kho', type: 'ref', refKind: 'WAREHOUSE' },
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ];
  protected readonly linkOf = (row: StockMoveSummaryView): string => `/inventory/moves/${row.id}`;

  constructor() {
    this.store.load();
  }
}
