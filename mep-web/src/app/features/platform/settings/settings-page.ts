import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { MepPageHeader } from '@ui';
import { DirectorExceptionSetting } from './director-exception-setting';
import { PercentSetting } from './percent-setting';

/** Cài đặt chung của doanh nghiệp, mỗi nhóm một khối. Người xem chỉ thấy nhóm mình có quyền xem. */
@Component({
  selector: 'mep-settings-page',
  imports: [DirectorExceptionSetting, MepPageHeader, PercentSetting],
  providers: [UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Cài đặt" />
    @if (seesApproval()) {
      <section aria-labelledby="settings-approval">
        <h2 id="settings-approval">Duyệt chứng từ</h2>
        <mep-director-exception-setting />
      </section>
    }
    @if (seesSales()) {
      <section aria-labelledby="settings-sales">
        <h2 id="settings-sales">Bán hàng</h2>
        <mep-percent-setting
          kind="max-discount"
          field="maxDiscountPercent"
          permission="sales.setting:update"
          label="Chiết khấu tối đa không cần duyệt ngoại lệ"
          help="Đơn bán có dòng chiết khấu cao hơn mức này thì đi luồng duyệt “Đơn bán vượt hạn mức hoặc chiết khấu”."
        />
      </section>
    }
    @if (seesPurchasing()) {
      <section aria-labelledby="settings-purchasing">
        <h2 id="settings-purchasing">Mua hàng</h2>
        <mep-percent-setting
          kind="price-tolerance"
          field="priceTolerancePercent"
          permission="purchasing.setting:update"
          label="Dung sai lệch giá giữa đơn mua và hóa đơn"
          help="Hóa đơn mua có giá lệch so với đơn mua nhiều hơn mức này thì cần thêm một cấp duyệt."
        />
      </section>
    }
  `,
  styles: `
    section {
      max-width: 60rem;
      margin-bottom: 2rem;
    }
  `,
})
export class SettingsPage implements TracksUnsavedChanges {
  readonly unsaved = inject(UnsavedChanges);
  private readonly session = inject(SessionStore);

  protected readonly seesApproval = computed(() => this.session.can('platform.tenant-setting:read'));
  protected readonly seesSales = computed(() => this.session.can('sales.setting:read'));
  protected readonly seesPurchasing = computed(() => this.session.can('purchasing.setting:read'));
}
