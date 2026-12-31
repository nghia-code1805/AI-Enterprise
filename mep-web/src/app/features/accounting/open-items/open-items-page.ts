import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { MepPageHeader, MepTab, MepTabs } from '@ui';
import { ClearingList } from './clearing-list';
import { ItemList } from './item-list';
import { PartnerDebts } from './partner-debts';

const TABS: readonly MepTab[] = [
  { key: 'partners', label: 'Theo đối tác' },
  { key: 'items', label: 'Từng khoản' },
  { key: 'clearings', label: 'Các lần khớp' },
];

/** Công nợ phải thu, phải trả: theo đối tác và tuổi nợ, từng khoản, và các lần khớp. */
@Component({
  selector: 'mep-open-items-page',
  imports: [ClearingList, ItemList, MepPageHeader, MepTabs, PartnerDebts, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Công nợ">
      @if (canClear()) {
        <a actions class="mep-button" routerLink="clear">Khớp công nợ</a>
      }
    </mep-page-header>
    <mep-tabs label="Công nợ" [tabs]="tabs" [active]="active()" (activeChange)="open($event)" />
    <section role="tabpanel" [id]="'panel-' + active()" [attr.aria-labelledby]="'tab-' + active()">
      @switch (active()) {
        @case ('items') {
          <mep-item-list />
        }
        @case ('clearings') {
          <mep-clearing-list />
        }
        @default {
          <mep-partner-debts />
        }
      }
    </section>
  `,
})
export class OpenItemsPage {
  /** Từ `?tab=`. */
  readonly tab = input<string>();

  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);
  protected readonly tabs = TABS;
  protected readonly active = computed(() => TABS.find(({ key }) => key === this.tab())?.key ?? 'partners');
  protected readonly canClear = computed(() => this.session.can('accounting.open-item:update'));

  protected open(tab: string): void {
    void this.router.navigate([], { queryParams: tab === 'partners' ? {} : { tab }, replaceUrl: true });
  }
}
