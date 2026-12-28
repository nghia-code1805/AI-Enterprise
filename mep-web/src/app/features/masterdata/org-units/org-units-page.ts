import { ChangeDetectionStrategy, Component, computed, effect, inject, input, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { OrgUnitView } from '@api/generated';
import { SessionStore } from '@core/session';
import { MepPageHeader } from '@ui';
import { MasterFilter, readMasterFilter } from '../common/master-status';
import { MasterTree, MasterTreeView } from '../common/master-tree';
import { childTypes, ORG_UNIT_TYPE } from './org-unit-types';
import { OrgUnits } from './org-unit.store';

/** Cơ cấu tổ chức dạng cây. Bộ lọc nằm trên địa chỉ trang. */
@Component({
  selector: 'mep-org-units-page',
  imports: [MasterTree, MepPageHeader, RouterLink],
  providers: [OrgUnits],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Cơ cấu tổ chức">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="/masterdata/org-units/new">Thêm pháp nhân</a>
      }
    </mep-page-header>
    <mep-master-tree
      label="Cơ cấu tổ chức"
      emptyText="Chưa có đơn vị nào. Bắt đầu từ pháp nhân."
      [headers]="headers"
      [all]="units.all"
      [found]="units.found"
      [filter]="filter()"
      [compare]="compare"
      [describe]="describe"
      (filterChange)="setFilter($event)"
    />
  `,
})
export class OrgUnitsPage {
  /** Từ `?q=`, `?status=`. */
  readonly q = input<string>();
  readonly status = input<string>();

  protected readonly units = inject(OrgUnits);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);

  protected readonly headers = ['Loại'];
  protected readonly canCreate = computed(() => this.session.can('masterdata.org-unit:create'));
  protected readonly filter = computed(() => {
    const [q, status] = [this.q(), this.status()];
    return readMasterFilter({ ...(q === undefined ? {} : { q }), ...(status === undefined ? {} : { status }) });
  });

  protected readonly compare = (a: OrgUnitView, b: OrgUnitView): number => a.code.localeCompare(b.code);
  protected readonly describe = (unit: OrgUnitView): MasterTreeView => ({
    cells: [ORG_UNIT_TYPE[unit.unitType]],
    link: `/masterdata/org-units/${unit.id}`,
    addLink:
      this.canCreate() && unit.status === 'ACTIVE' && childTypes(unit.unitType).length > 0
        ? this.router.createUrlTree(['/masterdata/org-units/new'], { queryParams: { parent: unit.id } })
        : null,
  });

  constructor() {
    this.units.all.load();
    effect(() => {
      const filter = this.filter();
      this.units.filter = filter;
      if (Object.keys(filter).length > 0) {
        untracked(() => this.units.found.load());
      }
    });
  }

  protected setFilter({ q, status }: MasterFilter): void {
    void this.router.navigate([], {
      queryParams: { q: q ?? null, status: status ?? null },
      queryParamsHandling: 'merge',
      replaceUrl: true,
    });
  }
}
