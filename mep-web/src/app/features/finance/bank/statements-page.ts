import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { MepColumn, MepDataTable, MepFilterBar, MepPageHeader, MepSelect } from '@ui';
import { CashAccounts } from '../common/cash-accounts';
import { StatementListStore, StatementRow } from './bank-statement.store';

type Row = StatementRow & { cashText: string };

/** Các sao kê đã nạp và mức đối chiếu của từng sao kê. */
@Component({
  selector: 'mep-statements-page',
  imports: [FormsModule, MepDataTable, MepFilterBar, MepPageHeader, MepSelect, RouterLink],
  providers: [StatementListStore, CashAccounts],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Sao kê ngân hàng">
      <ng-container actions>
        @if (canCreate()) {
          <a class="mep-button" routerLink="new">Nạp từ tệp</a>
        }
        <a class="mep-button mep-button-secondary" routerLink="requests">Lấy từ ngân hàng</a>
      </ng-container>
    </mep-page-header>
    <mep-filter-bar [searchable]="false" [active]="filtered()" (cleared)="store.setFilter({})">
      <mep-select
        ariaLabel="Tài khoản ngân hàng"
        emptyLabel="Mọi tài khoản"
        [options]="accounts.everyBank()"
        [ngModel]="store.filter().cashAccountId ?? null"
        (ngModelChange)="choose($event)"
      />
    </mep-filter-bar>
    <mep-data-table
      label="Sao kê ngân hàng"
      emptyText="Chưa nạp sao kê nào."
      [columns]="columns"
      [rows]="rows()"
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
export class StatementsPage {
  protected readonly store = inject(StatementListStore);
  protected readonly accounts = inject(CashAccounts);
  private readonly session = inject(SessionStore);

  protected readonly rows = computed<readonly Row[]>(() =>
    this.store.items().map((row) => ({ ...row, cashText: this.accounts.nameOf(row.cashAccountId) })),
  );
  protected readonly filtered = computed(() => this.store.filter().cashAccountId !== undefined);
  protected readonly canCreate = computed(() => this.session.can('finance.bank-statement:create'));
  protected readonly columns: readonly MepColumn<Row>[] = [
    { field: 'statementNo', header: 'Số sao kê', sortable: true },
    { field: 'cashText', header: 'Tài khoản' },
    { field: 'periodFrom', header: 'Từ ngày', type: 'date', sortable: true },
    { field: 'periodTo', header: 'Đến ngày', type: 'date' },
    { field: 'closingBalance', header: 'Số dư cuối', type: 'money' },
    { field: 'progress', header: 'Đã xử lý' },
    {
      field: 'state',
      header: 'Đối chiếu',
      type: 'tag',
      tags: { DONE: { label: 'Xong', tone: 'good' }, OPEN: { label: 'Còn việc', tone: 'waiting' } },
    },
  ];
  protected readonly linkOf = ({ id }: Row): string => `/finance/bank-statements/${id}`;

  constructor() {
    this.store.load();
  }

  protected choose(cashAccountId: string | null): void {
    if ((this.store.filter().cashAccountId ?? null) !== cashAccountId) {
      this.store.setFilter(cashAccountId === null ? {} : { cashAccountId });
    }
  }
}
