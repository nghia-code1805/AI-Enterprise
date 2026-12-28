import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import type { SupplierView } from '@api/generated';
import { UnsavedChanges } from '@core/forms';
import { PARTNER, SUPPLIER_META } from '../partners/partner';
import type { PartnerFormValue } from '../partners/partner-form';
import { PartnerFrame } from '../partners/partner-frame';
import { PartnerPage } from '../partners/partner-page';
import { SupplierStore } from './supplier.store';

/** Thêm nhà cung cấp, và trang chi tiết. Không có hạn mức công nợ. */
@Component({
  selector: 'mep-supplier-page',
  imports: [PartnerFrame],
  providers: [{ provide: PARTNER, useValue: SUPPLIER_META }, SupplierStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<mep-partner-frame [page]="this" />`,
})
export class SupplierPage extends PartnerPage<SupplierView> {
  readonly store = inject(SupplierStore);

  protected create(value: PartnerFormValue, done: (added: SupplierView) => void): void {
    this.store.create(value, ({ body }) => {
      done(body);
    });
  }

  protected update({ name, taxCode, address, paymentTermDays, rating }: PartnerFormValue, done: () => void): void {
    this.store.save({ name, taxCode, address, paymentTermDays, rating }, done);
  }
}
