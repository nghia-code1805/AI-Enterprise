import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { OpenItemClearingDetailView } from '@api/generated';
import { SessionStore } from '@core/session';
import { relatedData, RowCommands } from '@core/state';
import { askThen } from '@shared/notify/ask-then';
import { Notifier } from '@shared/notify/notifier';
import { MepDate, MepMoney, MepPageHeader, MepRef, MepTag } from '@ui';
import { CLEARING_KIND, CLEARING_STATUS, PARTNER_NAME } from '../common/names';
import { openItemName } from '../common/open-item-choice';
import { CLEARING_TOPIC, OpenItems } from './open-item.store';

/** Một lần khớp công nợ: nối khoản nào với khoản nào, và hủy được khi khớp nhầm. */
@Component({
  selector: 'mep-clearing-page',
  imports: [MepDate, MepMoney, MepPageHeader, MepRef, MepTag, RouterLink],
  providers: [RowCommands],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let found = loaded.data();
    <mep-page-header
      title="Lần khớp công nợ"
      backLink="/accounting/open-items"
      [backQuery]="{ tab: 'clearings' }"
      backLabel="Các lần khớp"
    >
      @if (found !== null) {
        <mep-tag status [label]="statuses[found.clearing.status].label" [tone]="statuses[found.clearing.status].tone" />
      }
      <ng-container actions>
        @if (canCancel()) {
          <button
            type="button"
            class="mep-button mep-button-secondary"
            [disabled]="commands.busy()"
            (click)="cancelClearing()"
          >
            Hủy lần khớp
          </button>
        }
      </ng-container>
    </mep-page-header>
    @if (found !== null) {
      @if (found.clearing.kind === 'NETTING' && found.clearing.status === 'ACTIVE') {
        <p class="mep-form-hint">Lần khớp này do chứng từ bù trừ sinh ra: muốn bỏ thì lập phiếu đảo cho chứng từ đó.</p>
      }
      <dl class="mep-facts">
        <div>
          <dt>Số tiền</dt>
          <dd><mep-money [value]="found.clearing.amount" /></dd>
        </div>
        <div>
          <dt>Cách khớp</dt>
          <dd>{{ kinds[found.clearing.kind] }}</dd>
        </div>
        <div>
          <dt>{{ partners[found.clearing.partnerType] }}</dt>
          <dd><mep-ref [kind]="found.clearing.partnerType" [id]="found.clearing.partnerId" /></dd>
        </div>
        <div>
          <dt>Tài khoản</dt>
          <dd>{{ found.clearing.accountCode }}</dd>
        </div>
        <div>
          <dt>Người khớp</dt>
          <dd>
            <mep-ref kind="USER" [id]="found.clearing.createdBy" />,
            <mep-date [value]="found.clearing.createdAt" mode="datetime" />
          </dd>
        </div>
        @if (found.clearing.note !== null) {
          <div>
            <dt>Ghi chú</dt>
            <dd>{{ found.clearing.note }}</dd>
          </div>
        }
        @if (found.clearing.cancelledBy !== null) {
          <div>
            <dt>Người hủy</dt>
            <dd>
              <mep-ref kind="USER" [id]="found.clearing.cancelledBy" />,
              <mep-date [value]="found.clearing.cancelledAt" mode="datetime" />
            </dd>
          </div>
          <div>
            <dt>Lý do hủy</dt>
            <dd>{{ found.clearing.cancelReason }}</dd>
          </div>
        }
      </dl>
      <h2>Các khoản được khớp</h2>
      <ul class="mep-row-list" data-testid="clearing-lines">
        @for (line of found.lines; track line.openItemId) {
          <li>
            <a [routerLink]="'/accounting/open-items/' + line.openItemId">{{
              name(line.openItem, line.openItem.docNo)
            }}</a>
            <span>bên {{ line.openItem.side === 'DEBIT' ? 'Nợ' : 'Có' }}</span>
            <mep-money [value]="line.amount" />
          </li>
        }
      </ul>
    } @else if (loaded.failed()) {
      <p role="alert">
        Không mở được lần khớp này.
        <button type="button" class="mep-link-button" (click)="loaded.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
})
export class ClearingPage {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();

  protected readonly commands = inject(RowCommands);
  private readonly api = inject(OpenItems);
  private readonly session = inject(SessionStore);
  private readonly notifier = inject(Notifier);

  protected readonly loaded = relatedData<{ id: string }, OpenItemClearingDetailView | null>(
    computed(() => ({ id: this.id() })),
    [CLEARING_TOPIC],
    null,
    ({ id }) => this.api.clearing(id),
  );
  protected readonly name = openItemName;
  protected readonly partners = PARTNER_NAME;
  protected readonly kinds = CLEARING_KIND;
  protected readonly statuses = CLEARING_STATUS;
  protected readonly canCancel = computed(() => {
    const clearing = this.loaded.data()?.clearing;
    return (
      clearing?.status === 'ACTIVE' && clearing.kind !== 'NETTING' && this.session.can('accounting.open-item:cancel')
    );
  });

  protected cancelClearing(): void {
    const clearing = this.loaded.data()?.clearing;
    if (clearing === undefined) {
      return;
    }
    askThen(
      this.notifier,
      {
        title: 'Hủy lần khớp này?',
        message: 'Các khoản trở lại còn mở đúng số đã khớp. Sổ cái không đổi.',
        acceptLabel: 'Hủy lần khớp',
        danger: true,
        comment: { label: 'Lý do', required: true, minLength: 10 },
      },
      this.loaded.data,
      () => !this.commands.busy(),
      ({ comment }) =>
        this.commands.add(
          (key) => this.api.cancel(clearing, comment ?? '', key),
          () => {
            this.notifier.info({ title: 'Đã hủy lần khớp' });
            this.loaded.reload();
          },
        ),
    );
  }
}
