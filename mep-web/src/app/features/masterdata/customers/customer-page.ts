import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import type { CustomerView } from '@api/generated';
import { UnsavedChanges } from '@core/forms';
import type { MepTab } from '@ui';
import { CUSTOMER_META, PARTNER } from '../partners/partner';
import type { PartnerFormValue } from '../partners/partner-form';
import { PartnerFrame } from '../partners/partner-frame';
import { PartnerPage } from '../partners/partner-page';
import { CustomerCreditTab } from './customer-credit-tab';
import { CustomerStore } from './customer.store';

/** Thêm khách hàng, và trang chi tiết: ngoài các thẻ chung của đối tác còn thẻ hạn mức công nợ. */
@Component({
  selector: 'mep-customer-page',
  imports: [CustomerCreditTab, PartnerFrame],
  providers: [{ provide: PARTNER, useValue: CUSTOMER_META }, CustomerStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-partner-frame [page]="this">
      @if (active() === 'credit' && store.doc(); as customer) {
        <mep-customer-credit-tab [customer]="customer" />
      }
    </mep-partner-frame>
  `,
})
export class CustomerPage extends PartnerPage<CustomerView> {
  readonly store = inject(CustomerStore);

  protected override ownTabs(): MepTab[] {
    return ['update', 'approve'].some((action) => this.session.can(`masterdata.customer-credit-limit:${action}`))
      ? [{ key: 'credit', label: 'Hạn mức công nợ' }]
      : [];
  }

  protected create(value: PartnerFormValue, done: (added: CustomerView) => void): void {
    this.store.create({ code: value.code, ...details(value) }, ({ body }) => {
      done(body);
    });
  }

  protected update(value: PartnerFormValue, done: () => void): void {
    this.store.save({ kind: 'details', body: details(value) }, done);
  }
}

const details = ({ name, taxCode, address, paymentTermDays }: PartnerFormValue) => ({
  name,
  taxCode,
  address,
  paymentTermDays,
});
