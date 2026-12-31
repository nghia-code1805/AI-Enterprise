import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { MepColumn, MepDataTable, MepFilterBar, MepPageHeader, MepSelect } from '@ui';
import { PostingRuleListStore, RULE_EVENTS, RULE_STATUS, RuleRow } from './posting-rule.store';

/** Quy tắc hạch toán của từng loại chứng từ nghiệp vụ. */
@Component({
  selector: 'mep-posting-rules-page',
  imports: [FormsModule, MepDataTable, MepFilterBar, MepPageHeader, MepSelect, RouterLink],
  providers: [PostingRuleListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Quy tắc hạch toán">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Thêm quy tắc</a>
      }
      <p>
        Mỗi loại chứng từ nghiệp vụ ghi Nợ, ghi Có tài khoản nào. Chứng từ dùng quy tắc có ngày hiệu lực gần nhất không
        sau ngày của nó; số đã ghi sổ không đổi khi sửa quy tắc.
      </p>
    </mep-page-header>
    <mep-filter-bar [searchable]="false" [active]="filtered()" (cleared)="store.setFilter({})">
      <mep-select
        ariaLabel="Loại chứng từ"
        emptyLabel="Mọi loại"
        [options]="events"
        [ngModel]="store.filter().eventCode ?? null"
        (ngModelChange)="setEvent($event)"
      />
    </mep-filter-bar>
    <mep-data-table
      label="Quy tắc hạch toán"
      emptyText="Chưa có quy tắc nào."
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
export class PostingRulesPage {
  protected readonly store = inject(PostingRuleListStore);
  private readonly session = inject(SessionStore);

  protected readonly events = RULE_EVENTS;
  protected readonly filtered = computed(() => this.store.filter().eventCode !== undefined);
  protected readonly canCreate = computed(() => this.session.can('accounting.posting-rule:create'));
  protected readonly columns: readonly MepColumn<RuleRow>[] = [
    { field: 'eventText', header: 'Loại chứng từ' },
    { field: 'eventCode', header: 'Mã', sortable: true },
    { field: 'effectiveFrom', header: 'Hiệu lực từ', type: 'date', sortable: true },
    { field: 'description', header: 'Diễn giải' },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: RULE_STATUS },
  ];
  protected readonly linkOf = ({ id }: RuleRow): string => `/accounting/posting-rules/${id}`;

  constructor() {
    this.store.load();
  }

  protected setEvent(eventCode: string | null): void {
    this.store.setFilter(eventCode === null ? {} : { eventCode });
  }
}
