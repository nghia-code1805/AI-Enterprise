import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Lookups } from '@shared/lookups';
import { optionsOf } from '@shared/records';
import { MepColumn, MepDocumentList, MepLookup, MepPageHeader, MepSelect } from '@ui';
import { LEDGER_SOURCE } from '../common/names';
import { EntryListStore, EntryRow } from './entry.store';

/** Sổ cái: mọi bút toán của doanh nghiệp, chỉ đọc. */
@Component({
  selector: 'mep-entries-page',
  imports: [FormsModule, MepDocumentList, MepLookup, MepPageHeader, MepSelect],
  providers: [EntryListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Sổ cái">
      <p>Bút toán không sửa, không xóa. Sai thì lập phiếu đảo ở chứng từ gốc.</p>
    </mep-page-header>
    <mep-document-list
      #list
      label="Bút toán"
      placeholder="Tìm số chứng từ, diễn giải"
      dateLabel="Ngày hạch toán"
      emptyText="Chưa có bút toán nào trong khoảng ngày này."
      [withStatus]="false"
      [store]="store"
      [columns]="columns"
      [rowLink]="linkOf"
    >
      <mep-lookup
        class="mep-entry-filter"
        ariaLabel="Tài khoản"
        placeholder="Mọi tài khoản"
        [compact]="true"
        [search]="accounts"
        [resolve]="lookups.resolveAccount"
        [ngModel]="store.filter().accountCode ?? null"
        (ngModelChange)="list.set('accountCode', $event)"
      />
      <mep-lookup
        class="mep-entry-filter"
        ariaLabel="Đơn vị"
        placeholder="Mọi đơn vị"
        [compact]="true"
        [search]="lookups.orgUnits"
        [resolve]="resolveOrgUnit"
        [ngModel]="store.filter().orgUnitId ?? null"
        (ngModelChange)="list.set('orgUnitId', $event)"
      />
      <mep-select
        ariaLabel="Nguồn"
        emptyLabel="Mọi nguồn"
        [options]="sources"
        [ngModel]="store.filter().source ?? null"
        (ngModelChange)="list.set('source', $event)"
      />
    </mep-document-list>
  `,
  styles: `
    .mep-entry-filter {
      flex: 0 1 15rem;
    }
  `,
})
export class EntriesPage {
  protected readonly store = inject(EntryListStore);
  protected readonly lookups = inject(Lookups);

  protected readonly accounts = this.lookups.accounts();
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly sources = optionsOf(LEDGER_SOURCE);
  protected readonly columns: readonly MepColumn<EntryRow>[] = [
    { field: 'entryDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'docText', header: 'Chứng từ' },
    { field: 'description', header: 'Diễn giải' },
    { field: 'sourceText', header: 'Nguồn' },
    { field: 'orgUnitId', header: 'Đơn vị', type: 'ref', refKind: 'ORG_UNIT' },
    { field: 'totalAmount', header: 'Số tiền', type: 'money' },
  ];
  protected readonly linkOf = ({ id }: EntryRow): string => `/accounting/entries/${id}`;

  constructor() {
    this.store.load();
  }
}
