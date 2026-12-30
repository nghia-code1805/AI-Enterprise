import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { Router } from '@angular/router';
import { SessionStore } from '@core/session';
import { MepPageHeader, MepTab, MepTabs } from '@ui';
import { ExpiringLots, LowStock } from './alert-table';
import { LotDeviations } from './lot-deviations';

/** Cảnh báo của kho: sắp hết hàng, sắp hết hạn, và các lần xuất lấy khác lô gợi ý. */
@Component({
  selector: 'mep-alerts-page',
  imports: [ExpiringLots, LotDeviations, LowStock, MepPageHeader, MepTabs],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Cảnh báo kho" />
    <mep-tabs label="Loại cảnh báo" [tabs]="tabs()" [active]="active()" (activeChange)="open($event)" />
    <section role="tabpanel" [id]="'panel-' + active()" [attr.aria-labelledby]="'tab-' + active()">
      @switch (active()) {
        @case ('expiring') {
          <mep-expiring-lots />
        }
        @case ('lots') {
          <mep-lot-deviations />
        }
        @default {
          <mep-low-stock />
        }
      }
    </section>
  `,
})
export class AlertsPage {
  /** Từ `?tab=`. */
  readonly tab = input<string>();
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);

  protected readonly tabs = computed<readonly MepTab[]>(() => [
    { key: 'low', label: 'Sắp hết hàng' },
    { key: 'expiring', label: 'Sắp hết hạn' },
    // Thẻ này đọc phiếu kho, không phải tồn kho.
    ...(this.session.can('inventory.stock-move:read') ? [{ key: 'lots', label: 'Xuất khác lô gợi ý' }] : []),
  ]);
  protected readonly active = computed(() => this.tabs().find(({ key }) => key === this.tab())?.key ?? 'low');

  /** Giữ kho đang chọn; số trang của thẻ kia thì bỏ. */
  protected open(tab: string): void {
    void this.router.navigate([], {
      queryParams: { tab, page: null, size: null },
      queryParamsHandling: 'merge',
      replaceUrl: true,
    });
  }
}
