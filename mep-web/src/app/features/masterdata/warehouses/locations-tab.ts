import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { LocationView, WarehouseView } from '@api/generated';
import { SessionStore } from '@core/session';
import type { MasterFilter } from '../common/master-status';
import { MasterTree, MasterTreeView } from '../common/master-tree';
import { childLocationTypes, LOCATION_TYPE } from './warehouse-names';
import { WarehouseLocations } from './warehouse.store';

/** Thứ tự lấy hàng trước, vị trí chưa khai thứ tự đứng sau cùng, rồi tới mã: như thứ tự gợi ý ô của lõi. */
function byPickOrder(a: LocationView, b: LocationView): number {
  if (a.pickOrder !== b.pickOrder) {
    return a.pickOrder === null ? 1 : b.pickOrder === null ? -1 : a.pickOrder - b.pickOrder;
  }
  return a.code.localeCompare(b.code);
}

/** Thẻ "Vị trí" của kho: cây khu, kệ, ô theo thứ tự lấy hàng. */
@Component({
  selector: 'mep-locations-tab',
  imports: [MasterTree, RouterLink],
  providers: [WarehouseLocations],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (canCreate()) {
      <p><a class="mep-button" [routerLink]="base() + '/new'">Thêm khu</a></p>
    }
    <mep-master-tree
      label="Vị trí trong kho"
      emptyText="Kho chưa chia vị trí. Hàng vẫn nhập, xuất được mà không cần vị trí."
      [headers]="headers"
      [all]="locations.all"
      [found]="locations.found"
      [filter]="filter()"
      [compare]="compare"
      [describe]="describe()"
      (filterChange)="filter.set($event)"
    />
  `,
})
export class LocationsTab {
  readonly warehouse = input.required<WarehouseView>();

  protected readonly locations = inject(WarehouseLocations);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);

  protected readonly headers = ['Loại', 'Thứ tự lấy hàng'];
  protected readonly compare = byPickOrder;
  protected readonly filter = signal<MasterFilter>({});
  private readonly warehouseId = computed(() => this.warehouse().id);
  protected readonly base = computed(() => `/masterdata/warehouses/${this.warehouseId()}/locations`);
  protected readonly canCreate = computed(
    () => this.session.can('masterdata.location:create') && this.warehouse().status === 'ACTIVE',
  );

  protected readonly describe = computed(() => {
    const base = this.base();
    const canCreate = this.canCreate();
    return (location: LocationView): MasterTreeView => ({
      cells: [LOCATION_TYPE[location.locationType], location.pickOrder === null ? '—' : String(location.pickOrder)],
      link: `${base}/${location.id}`,
      addLink:
        canCreate && location.status === 'ACTIVE' && childLocationTypes(location.locationType).length > 0
          ? this.router.createUrlTree([`${base}/new`], { queryParams: { parent: location.id } })
          : null,
    });
  });

  constructor() {
    effect(() => {
      this.locations.warehouseId = this.warehouseId();
      untracked(() => this.locations.all.load());
    });
    effect(() => {
      const filter = this.filter();
      this.locations.filter = filter;
      if (Object.keys(filter).length > 0) {
        untracked(() => this.locations.found.load());
      }
    });
  }
}
