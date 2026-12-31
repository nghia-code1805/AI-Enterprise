import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { optionsOf } from '@shared/records';
import { MepColumn, MepDataTable, MepDate, MepFilterBar, MepMoney, MepSelect } from '@ui';
import { changeFilter } from '../common/filters';
import { PARTNER_NAME } from '../common/names';
import { DebtTotals, isPartnerType, PartnerDebtRow, PartnerDebtStore } from './open-item.store';
import { PartnerFilter } from './partner-filter';

const AGES = [
  { field: 'notDue', header: 'Chưa đến hạn' },
  { field: 'overdue1To30', header: 'Quá hạn 1–30 ngày' },
  { field: 'overdue31To60', header: '31–60 ngày' },
  { field: 'overdue61To90', header: '61–90 ngày' },
  { field: 'overdueOver90', header: 'Trên 90 ngày' },
  { field: 'noDueDate', header: 'Không có hạn' },
] as const;

/** Công nợ của từng khách hàng hoặc nhà cung cấp, chia theo tuổi nợ. */
@Component({
  selector: 'mep-partner-debts',
  imports: [FormsModule, MepDataTable, MepDate, MepFilterBar, MepMoney, MepSelect, PartnerFilter],
  providers: [DebtTotals, PartnerDebtStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let filter = store.filter();
    <mep-filter-bar [searchable]="false" [active]="filtered()" (cleared)="clear()">
      <mep-select
        ariaLabel="Công nợ của"
        [options]="types"
        [ngModel]="filter.partnerType"
        (ngModelChange)="setType($event)"
      />
      <mep-partner-filter
        [partnerType]="filter.partnerType"
        [partnerId]="filter.partnerId ?? null"
        (chosen)="setPartner($event)"
      />
      <label>
        <input type="checkbox" [checked]="filter.overdueOnly !== undefined" (change)="toggleOverdue()" />
        Chỉ đối tác có nợ quá hạn
      </label>
    </mep-filter-bar>
    @if (totals.value(); as sums) {
      <p class="mep-form-hint" data-testid="debt-as-of">
        Tính tới hết ngày <mep-date [value]="sums.asOf" />. Muốn xem ngày cũ thì mở sổ chi tiết theo đối tác.
      </p>
      <dl class="mep-totals" data-testid="debt-totals">
        <div>
          <dt>{{ filter.partnerType === 'CUSTOMER' ? 'Tổng phải thu' : 'Tổng phải trả' }}</dt>
          <dd><mep-money [value]="sums.amounts.total" /></dd>
        </div>
        <div>
          <dt>Trong đó quá hạn</dt>
          <dd><mep-money [value]="sums.amounts.overdue" /></dd>
        </div>
        <div>
          <dt>{{ filter.partnerType === 'CUSTOMER' ? 'Khách trả trước' : 'Đã trả trước' }}</dt>
          <dd><mep-money [value]="sums.amounts.prepaid" /></dd>
        </div>
      </dl>
    }
    <mep-data-table
      label="Công nợ theo đối tác"
      [emptyText]="'Không còn công nợ nào của ' + (filter.partnerType === 'CUSTOMER' ? 'khách hàng.' : 'nhà cung cấp.')"
      [columns]="columns()"
      [rows]="store.items()"
      [totalItems]="store.totalItems()"
      [page]="store.page()"
      [size]="store.size()"
      [sort]="store.sort()"
      [loading]="store.loading()"
      [rowLink]="linkOf()"
      [filtered]="filtered()"
      [error]="store.error()?.detail ?? null"
      (pageChange)="store.setPage($event.page, $event.size)"
      (sortChange)="store.setSort($event)"
      (retry)="store.reload()"
      (clearFilter)="clear()"
    />
  `,
})
export class PartnerDebts {
  protected readonly store = inject(PartnerDebtStore);
  protected readonly totals = inject(DebtTotals);

  protected readonly types = optionsOf(PARTNER_NAME);
  protected readonly filtered = computed(() => Object.keys(this.store.filter()).length > 1);
  protected readonly columns = computed<readonly MepColumn<PartnerDebtRow>[]>(() => [
    {
      field: 'id',
      header: PARTNER_NAME[this.store.filter().partnerType],
      type: 'ref',
      refKind: this.store.filter().partnerType,
    },
    { field: 'total', header: 'Tổng nợ', type: 'money', sortable: true },
    { field: 'overdue', header: 'Quá hạn', type: 'money', sortable: true },
    ...AGES.map((age) => ({ ...age, type: 'money' as const })),
    { field: 'prepaid', header: 'Trả trước', type: 'money', sortable: true },
  ]);
  protected readonly linkOf = computed(() => {
    const { partnerType } = this.store.filter();
    return ({ id }: PartnerDebtRow): string =>
      `/accounting/open-items?tab=items&partnerType=${partnerType}&partnerId=${id}`;
  });

  constructor() {
    this.store.load();
  }

  protected setType(type: string | null): void {
    if (isPartnerType(type)) {
      changeFilter(this.store, { partnerType: type, partnerId: null });
    }
  }

  protected setPartner(partnerId: string | null): void {
    changeFilter(this.store, { partnerId });
  }

  protected toggleOverdue(): void {
    changeFilter(this.store, { overdueOnly: this.store.filter().overdueOnly === undefined ? 'true' : null });
  }

  protected clear(): void {
    changeFilter(this.store, { partnerId: null, overdueOnly: null });
  }
}
