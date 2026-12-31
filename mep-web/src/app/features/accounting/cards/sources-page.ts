import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDocumentList, MepLookup, MepPageHeader } from '@ui';
import { CARD } from './card';
import { CardTabs } from './card-tabs';
import { SourceListStore, SourceRow } from './card.store';

/** Danh sách chứng từ ghi tăng tài sản, hoặc ghi nhận chi phí chờ phân bổ. */
@Component({
  selector: 'mep-sources-page',
  imports: [CardTabs, FormsModule, MepDocumentList, MepLookup, MepPageHeader, RouterLink],
  providers: [SourceListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header [title]="meta.title">
      @if (canCreate()) {
        <a actions class="mep-button" [routerLink]="meta.source.path + '/new'">{{ meta.source.addLabel }}</a>
      }
    </mep-page-header>
    <mep-card-tabs active="sources" />
    <section role="tabpanel" id="panel-sources" aria-labelledby="tab-sources">
      <mep-document-list
        #list
        [label]="meta.source.label"
        placeholder="Tìm số chứng từ, diễn giải"
        dateLabel="Ngày chứng từ"
        emptyText="Chưa có chứng từ nào trong khoảng ngày này."
        [store]="store"
        [columns]="columns"
        [rowLink]="linkOf"
      >
        <mep-lookup
          class="mep-source-filter"
          ariaLabel="Nhà cung cấp"
          placeholder="Mọi nhà cung cấp"
          [compact]="true"
          [search]="lookups.suppliers"
          [resolve]="resolveSupplier"
          [ngModel]="store.filter().supplierId ?? null"
          (ngModelChange)="list.set('supplierId', $event)"
        />
      </mep-document-list>
    </section>
  `,
  styles: `
    .mep-source-filter {
      flex: 0 1 18rem;
    }
  `,
})
export class SourcesPage {
  protected readonly meta = inject(CARD);
  protected readonly store = inject(SourceListStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly resolveSupplier = this.lookups.resolve('SUPPLIER');
  protected readonly columns: readonly MepColumn<SourceRow>[] = [
    { field: 'docNo', header: 'Số', sortable: true, emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'code', header: 'Mã thẻ' },
    { field: 'name', header: 'Tên thẻ' },
    { field: 'supplierId', header: 'Nhà cung cấp', type: 'ref', refKind: 'SUPPLIER' },
    { field: 'kindText', header: 'Ghi chú' },
    { field: 'amount', header: this.meta.names.total, type: 'money' },
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ];
  protected readonly linkOf = ({ id }: SourceRow): string => `${this.meta.source.path}/${id}`;
  protected readonly canCreate = computed(() => this.session.can(`${this.meta.source.permission}:create`));

  constructor() {
    this.store.load();
  }
}
