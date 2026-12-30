import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDocumentList, MepLookup, MepPageHeader } from '@ui';
import { CreditNoteListStore, CreditNoteRow } from './credit-note.store';

/** Danh sách chứng từ giảm công nợ nhà cung cấp. */
@Component({
  selector: 'mep-credit-notes-page',
  imports: [FormsModule, MepDocumentList, MepLookup, MepPageHeader, RouterLink],
  providers: [CreditNoteListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Giảm công nợ nhà cung cấp">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập giảm công nợ</a>
      }
    </mep-page-header>
    <mep-document-list
      #list
      label="Giảm công nợ nhà cung cấp"
      placeholder="Tìm số chứng từ, số hóa đơn, diễn giải"
      dateLabel="Ngày chứng từ"
      emptyText="Chưa có chứng từ giảm công nợ nào trong khoảng ngày này."
      [store]="store"
      [columns]="columns()"
      [rowLink]="linkOf"
    >
      <mep-lookup
        class="mep-credits-supplier"
        ariaLabel="Nhà cung cấp"
        placeholder="Mọi nhà cung cấp"
        [compact]="true"
        [search]="lookups.suppliers"
        [resolve]="resolveSupplier"
        [ngModel]="store.filter().supplierId ?? null"
        (ngModelChange)="list.set('supplierId', $event)"
      />
    </mep-document-list>
  `,
  styles: `
    .mep-credits-supplier {
      flex: 0 1 18rem;
    }
  `,
})
export class CreditNotesPage {
  protected readonly store = inject(CreditNoteListStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly canCreate = computed(
    () => this.session.can('purchasing.supplier-credit-note:create') && this.session.can('purchasing.price:read'),
  );
  protected readonly resolveSupplier = this.lookups.resolve('SUPPLIER');
  protected readonly columns = computed<readonly MepColumn<CreditNoteRow>[]>(() => [
    { field: 'docNo', header: 'Số', sortable: true, emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'supplierId', header: 'Nhà cung cấp', type: 'ref', refKind: 'SUPPLIER' },
    { field: 'paperNo', header: 'Hóa đơn điều chỉnh' },
    { field: 'kindText', header: 'Loại' },
    ...(this.session.can('purchasing.price:read')
      ? [{ field: 'totalAmount', header: 'Tổng tiền', type: 'money' } as const]
      : []),
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ]);
  protected readonly linkOf = (row: CreditNoteRow): string => `/purchasing/credit-notes/${row.id}`;

  constructor() {
    this.store.load();
  }
}
