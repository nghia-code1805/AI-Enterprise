import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { optionsOf } from '@shared/records';
import { MepColumn, MepDocumentList, MepPageHeader, MepSelect } from '@ui';
import { CARD, DISPOSAL_CREATE, DISPOSAL_PATH } from '../cards/card';
import { CardTabs } from '../cards/card-tabs';
import { DISPOSAL_KIND, DisposalListStore, DisposalRow } from './disposal.store';

/** Danh sách chứng từ ghi giảm tài sản cố định và chi phí chờ phân bổ. */
@Component({
  selector: 'mep-disposals-page',
  imports: [CardTabs, FormsModule, MepDocumentList, MepPageHeader, MepSelect, RouterLink],
  providers: [DisposalListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header [title]="title">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập chứng từ ghi giảm</a>
      }
    </mep-page-header>
    <mep-card-tabs active="disposals" />
    <section role="tabpanel" id="panel-disposals" aria-labelledby="tab-disposals">
      <mep-document-list
        #list
        label="Chứng từ ghi giảm"
        placeholder="Tìm số chứng từ, lý do"
        dateLabel="Ngày ghi giảm"
        emptyText="Chưa có chứng từ ghi giảm nào trong khoảng ngày này."
        [store]="store"
        [columns]="columns"
        [rowLink]="linkOf"
      >
        <mep-select
          ariaLabel="Hình thức"
          emptyLabel="Mọi hình thức"
          [options]="kinds"
          [ngModel]="store.filter().kind ?? null"
          (ngModelChange)="list.set('kind', $event)"
        />
        <mep-select
          ariaLabel="Hóa đơn bán"
          emptyLabel="Có hoặc chưa có hóa đơn"
          [options]="invoiceChoices"
          [ngModel]="store.filter().missingInvoice ?? null"
          (ngModelChange)="list.set('missingInvoice', $event)"
        />
      </mep-document-list>
    </section>
  `,
})
export class DisposalsPage {
  protected readonly store = inject(DisposalListStore);
  private readonly session = inject(SessionStore);

  protected readonly title = inject(CARD).title;
  protected readonly kinds = optionsOf(DISPOSAL_KIND);
  protected readonly invoiceChoices = [{ value: 'true', label: 'Nhượng bán chưa gắn hóa đơn bán' }];
  protected readonly columns: readonly MepColumn<DisposalRow>[] = [
    { field: 'docNo', header: 'Số', sortable: true, emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'kindName', header: 'Hình thức' },
    { field: 'reason', header: 'Lý do' },
    { field: 'kindText', header: 'Ghi chú' },
    { field: 'totalInitial', header: 'Giá trị ban đầu', type: 'money' },
    { field: 'totalWrittenOff', header: 'Giá trị còn lại đã ghi', type: 'money' },
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ];
  protected readonly linkOf = ({ id }: DisposalRow): string => `${DISPOSAL_PATH}/${id}`;
  protected readonly canCreate = computed(() => this.session.can(DISPOSAL_CREATE));

  constructor() {
    this.store.load();
  }
}
