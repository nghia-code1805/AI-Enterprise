import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { optionsOf } from '@shared/records';
import { MepColumn, MepDataTable, MepFilterBar, MepSelect } from '@ui';
import { changeFilter, FilterChange } from '../common/filters';
import { PARTNER_NAME } from '../common/names';
import { isPartnerType, ItemState, OpenItemFilter, OpenItemListStore, OpenItemRow } from './open-item.store';
import { PartnerFilter } from './partner-filter';

const STATES: Readonly<Record<ItemState, string>> = { OVERDUE: 'Đã quá hạn', CLEARED: 'Đã khớp hết' };

/** Từng khoản công nợ: mỗi dòng 131, 331 của sổ cái là một khoản. */
@Component({
  selector: 'mep-item-list',
  imports: [FormsModule, MepDataTable, MepFilterBar, MepSelect, PartnerFilter, RouterLink],
  providers: [OpenItemListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let filter = store.filter();
    <mep-filter-bar
      placeholder="Tìm số chứng từ"
      [search]="filter.q ?? null"
      [active]="filtered()"
      (searchChange)="set({ q: $event })"
      (cleared)="store.setFilter({})"
    >
      <mep-select
        ariaLabel="Công nợ của"
        emptyLabel="Khách hàng và nhà cung cấp"
        [options]="types"
        [ngModel]="filter.partnerType ?? null"
        (ngModelChange)="setType($event)"
      />
      @if (filter.partnerType; as type) {
        <mep-partner-filter
          [partnerType]="type"
          [partnerId]="filter.partnerId ?? null"
          (chosen)="set({ partnerId: $event })"
        />
      }
      <mep-select
        ariaLabel="Tình trạng"
        emptyLabel="Còn mở"
        [options]="states"
        [ngModel]="filter.state ?? null"
        (ngModelChange)="set({ state: $event })"
      />
    </mep-filter-bar>
    @if (canClear() && filter.partnerType !== undefined && filter.partnerId !== undefined) {
      <p>
        <a
          routerLink="/accounting/open-items/clear"
          [queryParams]="{ partnerType: filter.partnerType, partnerId: filter.partnerId }"
          >Khớp các khoản của đối tác này</a
        >
      </p>
    }
    <mep-data-table
      label="Các khoản công nợ"
      emptyText="Không còn khoản công nợ nào."
      [columns]="columns"
      [rows]="store.items()"
      [totalItems]="store.totalItems()"
      [page]="store.page()"
      [size]="store.size()"
      [sort]="store.sort()"
      [loading]="store.loading()"
      [rowLink]="linkOf"
      [filtered]="filtered()"
      [error]="store.error()?.detail ?? null"
      (pageChange)="store.setPage($event.page, $event.size)"
      (sortChange)="store.setSort($event)"
      (retry)="store.reload()"
      (clearFilter)="store.setFilter({})"
    />
  `,
})
export class ItemList {
  protected readonly store = inject(OpenItemListStore);
  private readonly session = inject(SessionStore);

  protected readonly types = optionsOf(PARTNER_NAME);
  protected readonly states = optionsOf(STATES);
  protected readonly filtered = computed(() => Object.keys(this.store.filter()).length > 0);
  protected readonly canClear = computed(() => this.session.can('accounting.open-item:update'));
  protected readonly columns: readonly MepColumn<OpenItemRow>[] = [
    { field: 'name', header: 'Chứng từ' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'dueDate', header: 'Hạn thanh toán', type: 'date', sortable: true },
    { field: 'partnerId', header: 'Đối tượng', type: 'ref', refKind: ({ partnerType }) => partnerType },
    { field: 'accountCode', header: 'Tài khoản' },
    { field: 'amount', header: 'Số ban đầu', type: 'money' },
    { field: 'receivable', header: 'Còn mở bên Nợ', type: 'money' },
    { field: 'payable', header: 'Còn mở bên Có', type: 'money' },
  ];
  protected readonly linkOf = ({ id }: OpenItemRow): string => `/accounting/open-items/${id}`;

  constructor() {
    this.store.load();
  }

  protected setType(type: string | null): void {
    changeFilter(this.store, { partnerType: isPartnerType(type) ? type : null, partnerId: null });
  }

  protected set(change: FilterChange<OpenItemFilter>): void {
    changeFilter(this.store, change);
  }
}
