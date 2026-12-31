import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { OpenItemDetailView } from '@api/generated';
import { SessionStore } from '@core/session';
import { relatedData } from '@core/state';
import { workLink } from '@shared/document';
import { MepDate, MepMoney, MepPageHeader, MepRef, MepTag } from '@ui';
import { CLEARING_KIND, CLEARING_STATUS, PARTNER_NAME } from '../common/names';
import { openItemName } from '../common/open-item-choice';
import { CLEARING_TOPIC, OPEN_ITEM_TOPIC, OpenItems } from './open-item.store';

/** Một khoản công nợ và các lần khớp đã chạm nó. */
@Component({
  selector: 'mep-open-item-page',
  imports: [MepDate, MepMoney, MepPageHeader, MepRef, MepTag, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let found = loaded.data();
    <mep-page-header
      backLink="/accounting/open-items"
      backLabel="Công nợ"
      [title]="found === null ? 'Khoản công nợ' : name(found.item, found.item.sourceDocNo)"
    >
      @if (found !== null) {
        <mep-tag
          status
          [label]="found.item.status === 'OPEN' ? 'Còn mở' : 'Đã khớp hết'"
          [tone]="found.item.status === 'OPEN' ? 'waiting' : 'good'"
        />
      }
      <ng-container actions>
        @if (canClear() && found !== null && found.item.status === 'OPEN') {
          <a
            class="mep-button"
            routerLink="/accounting/open-items/clear"
            [queryParams]="{ partnerType: found.item.partnerType, partnerId: found.item.partnerId }"
            >Khớp công nợ</a
          >
        }
      </ng-container>
    </mep-page-header>
    @if (found !== null) {
      <dl class="mep-facts">
        <div>
          <dt>Còn mở</dt>
          <dd data-testid="open-amount"><mep-money [value]="found.item.openAmount" /></dd>
        </div>
        <div>
          <dt>Số ban đầu</dt>
          <dd><mep-money [value]="found.item.amount" /></dd>
        </div>
        <div>
          <dt>Bên</dt>
          <dd>{{ found.item.side === 'DEBIT' ? 'Nợ' : 'Có' }} {{ found.item.accountCode }}</dd>
        </div>
        <div>
          <dt>{{ partners[found.item.partnerType] }}</dt>
          <dd><mep-ref [kind]="found.item.partnerType" [id]="found.item.partnerId" /></dd>
        </div>
        <div>
          <dt>Ngày chứng từ</dt>
          <dd><mep-date [value]="found.item.docDate" /></dd>
        </div>
        <div>
          <dt>Hạn thanh toán</dt>
          <dd><mep-date [value]="found.item.dueDate" /></dd>
        </div>
        <div>
          <dt>Đơn vị</dt>
          <dd><mep-ref kind="ORG_UNIT" [id]="found.item.orgUnitId" /></dd>
        </div>
        @if (document(); as link) {
          <div>
            <dt>Chứng từ gốc</dt>
            <dd><a [routerLink]="link.path" [queryParams]="link.query">Mở chứng từ</a></dd>
          </div>
        }
        @if (seesLedger()) {
          <div>
            <dt>Bút toán</dt>
            <dd><a [routerLink]="'/accounting/entries/' + found.item.journalEntryId">Mở bút toán</a></dd>
          </div>
        }
      </dl>
      <h2>Các lần khớp</h2>
      <ul class="mep-row-list" data-testid="clearings">
        @for (clearing of found.clearings; track clearing.clearingId) {
          <li>
            <a [routerLink]="'/accounting/open-items/clearings/' + clearing.clearingId">
              {{ kinds[clearing.kind] }} ngày <mep-date [value]="clearing.createdAt" />
            </a>
            <mep-money [value]="clearing.amount" />
            <mep-tag [label]="statuses[clearing.status].label" [tone]="statuses[clearing.status].tone" />
          </li>
        } @empty {
          <li>Chưa khớp với khoản nào.</li>
        }
      </ul>
    } @else if (loaded.failed()) {
      <p role="alert">
        Không mở được khoản công nợ này.
        <button type="button" class="mep-link-button" (click)="loaded.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
})
export class OpenItemPage {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();

  private readonly api = inject(OpenItems);
  private readonly session = inject(SessionStore);
  protected readonly loaded = relatedData<{ id: string }, OpenItemDetailView | null>(
    computed(() => ({ id: this.id() })),
    [OPEN_ITEM_TOPIC, CLEARING_TOPIC],
    null,
    ({ id }) => this.api.get(id),
  );
  protected readonly name = openItemName;
  protected readonly partners = PARTNER_NAME;
  protected readonly kinds = CLEARING_KIND;
  protected readonly statuses = CLEARING_STATUS;
  protected readonly canClear = computed(() => this.session.can('accounting.open-item:update'));
  protected readonly seesLedger = computed(() => this.session.canEverywhere('accounting.journal:read'));
  protected readonly document = computed(() => {
    const item = this.loaded.data()?.item;
    return item === undefined ? null : workLink({ type: item.sourceDocType, id: item.sourceDocId, party: null });
  });
}
