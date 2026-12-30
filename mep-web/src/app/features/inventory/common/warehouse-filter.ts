import { ChangeDetectionStrategy, Component, inject, model } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Lookups } from '@shared/lookups';
import { MepLookup } from '@ui';

/** Ô lọc theo kho của các danh sách ở phân hệ Kho: `<mep-warehouse-filter [value]="…" (valueChange)="…" />`. */
@Component({
  selector: 'mep-warehouse-filter',
  imports: [FormsModule, MepLookup],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-lookup
      ariaLabel="Kho"
      placeholder="Mọi kho"
      [compact]="true"
      [search]="lookups.warehouses"
      [resolve]="resolve"
      [ngModel]="value()"
      (ngModelChange)="value.set($event)"
    />
  `,
  styles: `
    :host {
      flex: 0 1 16rem;
    }
  `,
})
export class WarehouseFilter {
  readonly value = model<string | null>(null);

  protected readonly lookups = inject(Lookups);
  protected readonly resolve = this.lookups.resolve('WAREHOUSE');
}
