import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import { FormsModule } from '@angular/forms';
import type { PartnerType } from '@api/generated';
import { Lookups } from '@shared/lookups';
import { MepLookup } from '@ui';

/** Ô lọc theo một khách hàng hoặc một nhà cung cấp. */
@Component({
  selector: 'mep-partner-filter',
  imports: [FormsModule, MepLookup],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-lookup
      [ariaLabel]="supplier() ? 'Nhà cung cấp' : 'Khách hàng'"
      [placeholder]="supplier() ? 'Mọi nhà cung cấp' : 'Mọi khách hàng'"
      [compact]="true"
      [search]="supplier() ? lookups.suppliers : lookups.customers"
      [resolve]="supplier() ? resolveSupplier : resolveCustomer"
      [ngModel]="partnerId()"
      (ngModelChange)="chosen.emit($event)"
    />
  `,
  styles: `
    :host {
      flex: 0 1 20rem;
    }
  `,
})
export class PartnerFilter {
  readonly partnerType = input.required<PartnerType>();
  readonly partnerId = input.required<string | null>();
  readonly chosen = output<string | null>();

  protected readonly lookups = inject(Lookups);
  protected readonly resolveCustomer = this.lookups.resolve('CUSTOMER');
  protected readonly resolveSupplier = this.lookups.resolve('SUPPLIER');
  protected readonly supplier = computed(() => this.partnerType() === 'SUPPLIER');
}
