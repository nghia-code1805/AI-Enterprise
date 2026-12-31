import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepDataTable, MepFilterBar, MepLookup, MepPageHeader, MepSelect } from '@ui';
import { changeFilter } from '../common/filters';
import { CARD, CARD_STATUS, CardRow, CardStatus } from './card';
import { CardTabs } from './card-tabs';
import { CardListStore } from './card.store';

/** Danh sách thẻ tài sản cố định, hoặc thẻ chi phí chờ phân bổ. */
@Component({
  selector: 'mep-cards-page',
  imports: [CardTabs, FormsModule, MepDataTable, MepFilterBar, MepLookup, MepPageHeader, MepSelect, RouterLink],
  providers: [CardListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header [title]="meta.title">
      @if (canCreate()) {
        <a actions class="mep-button" [routerLink]="meta.source.path + '/new'">{{ meta.source.addLabel }}</a>
      }
      <p>{{ meta.intro }}</p>
    </mep-page-header>
    <mep-card-tabs active="cards" />
    <section role="tabpanel" id="panel-cards" aria-labelledby="tab-cards">
      <mep-filter-bar
        placeholder="Tìm mã, tên thẻ"
        [search]="store.filter().q ?? null"
        [active]="filtered()"
        (searchChange)="change({ q: $event })"
        (cleared)="store.setFilter({})"
      >
        <mep-lookup
          class="mep-card-filter"
          [ariaLabel]="meta.names.unit"
          placeholder="Mọi bộ phận"
          [compact]="true"
          [search]="lookups.orgUnits"
          [resolve]="resolveOrgUnit"
          [ngModel]="store.filter().orgUnitId ?? null"
          (ngModelChange)="change({ orgUnitId: $event })"
        />
        <mep-select
          ariaLabel="Trạng thái"
          emptyLabel="Mọi trạng thái"
          [options]="statuses"
          [ngModel]="store.filter().status ?? null"
          (ngModelChange)="change({ status: $event })"
        />
      </mep-filter-bar>
      <mep-data-table
        [label]="meta.title"
        [emptyText]="'Chưa có ' + meta.names.card + ' nào.'"
        [columns]="meta.columns"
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
    </section>
  `,
  styles: `
    .mep-card-filter {
      flex: 0 1 16rem;
    }
  `,
})
export class CardsPage {
  protected readonly meta = inject(CARD);
  protected readonly store = inject(CardListStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly statuses = (this.meta.kind === 'FIXED_ASSET'
    ? (['ACTIVE', 'DISPOSED', 'CANCELLED'] as const)
    : (['ACTIVE', 'ENDED', 'CANCELLED'] as const)
  ).map((value) => ({ value, label: CARD_STATUS[value].label }));
  protected readonly filtered = computed(() => Object.keys(this.store.filter()).length > 0);
  protected readonly canCreate = computed(() => this.session.can(`${this.meta.source.permission}:create`));
  protected readonly linkOf = ({ id }: CardRow): string => `${this.meta.path}/${id}`;

  constructor() {
    this.store.load();
  }

  protected change(change: { q?: string | null; status?: CardStatus | null; orgUnitId?: string | null }): void {
    changeFilter(this.store, change);
  }
}
