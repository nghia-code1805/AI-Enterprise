import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { SessionStore } from '@core/session';
import { MepPageHeader } from '@ui';
import { CostingPolicy } from './costing-policy';
import { ItemSettings } from './item-settings';

/** Cấu hình kho, mỗi nhóm một khối. Người xem chỉ thấy nhóm mình có quyền xem. */
@Component({
  selector: 'mep-inventory-settings-page',
  imports: [CostingPolicy, ItemSettings, MepPageHeader],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Cấu hình kho" />
    @if (seesPolicy()) {
      <section aria-labelledby="inventory-costing">
        <h2 id="inventory-costing">Phương pháp tính giá xuất kho</h2>
        <mep-costing-policy />
      </section>
    }
    @if (seesItems()) {
      <section aria-labelledby="inventory-items">
        <h2 id="inventory-items">Ô cố định và tồn tối thiểu</h2>
        <mep-item-settings />
      </section>
    }
  `,
})
export class InventorySettingsPage {
  private readonly session = inject(SessionStore);

  protected readonly seesPolicy = computed(() => this.session.can('inventory.costing-policy:read'));
  protected readonly seesItems = computed(() => this.session.can('inventory.item-setting:read'));
}
