import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { capitalize } from '@shared/records';
import { Notifier } from '@shared/notify/notifier';
import { MepDate, MepDocumentLink, MepMoney, MepPageHeader, MepProblemNote, MepRef, MepTag } from '@ui';
import { CARD, CARD_STATUS, CardChanges, DISPOSAL_CREATE, DISPOSAL_PATH } from './card';
import { CardEditForm } from './card-edit-form';
import { CardStore } from './card.store';

/** Một thẻ tài sản cố định hoặc thẻ chi phí chờ phân bổ. */
@Component({
  selector: 'mep-card-page',
  imports: [
    CardEditForm,
    MepDate,
    MepDocumentLink,
    MepMoney,
    MepPageHeader,
    MepProblemNote,
    MepRef,
    MepTag,
    RouterLink,
  ],
  providers: [CardStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let card = store.doc();
    <mep-page-header [backLink]="meta.path" [backLabel]="meta.title" [title]="title()">
      @if (card !== null) {
        <mep-tag status [label]="statuses[card.status].label" [tone]="statuses[card.status].tone" />
      }
      <ng-container actions>
        @if (card?.status === 'ACTIVE' && !editing()) {
          @if (canDispose()) {
            <a class="mep-button mep-button-secondary" [routerLink]="disposalPath" [queryParams]="disposalQuery()"
              >Ghi giảm</a
            >
          }
          @if (canUpdate()) {
            <button type="button" class="mep-button" [disabled]="!store.idle()" (click)="startEditing()">Sửa</button>
          }
        }
      </ng-container>
      <mep-problem-note [error]="card === null ? null : store.error()" [shownFields]="shownFields()" />
    </mep-page-header>
    @if (card !== null) {
      @if (editing()) {
        <mep-card-edit-form
          [card]="card"
          [busy]="store.saving()"
          [error]="store.error()"
          (submitted)="save($event)"
          (cancelled)="stopEditing()"
        />
      }
      <dl class="mep-facts">
        <div>
          <dt>{{ meta.names.total }}</dt>
          <dd><mep-money [value]="card.total" /></dd>
        </div>
        <div>
          <dt>{{ meta.names.used }}</dt>
          <dd><mep-money [value]="card.used" /></dd>
        </div>
        <div>
          <dt>{{ meta.names.remaining }}</dt>
          <dd data-testid="card-remaining"><mep-money [value]="card.remaining" /></dd>
        </div>
        <div>
          <dt>{{ meta.names.months }}</dt>
          <dd>{{ card.months }}</dd>
        </div>
        <div>
          <dt>{{ meta.names.start }}</dt>
          <dd><mep-date [value]="card.start" /></dd>
        </div>
        @if (card.firstRun !== null) {
          <div>
            <dt>Khấu hao từ</dt>
            <dd><mep-date [value]="card.firstRun" /></dd>
          </div>
        }
        @if (!editing()) {
          <div>
            <dt>{{ meta.names.unit }}</dt>
            <dd><mep-ref kind="ORG_UNIT" [id]="card.orgUnitId" /></dd>
          </div>
          <div>
            <dt>{{ meta.names.expenseAccount }}</dt>
            <dd>{{ card.expenseAccount }}</dd>
          </div>
        }
        <div>
          <dt>{{ meta.names.account }}</dt>
          <dd>{{ card.account }}</dd>
        </div>
        @if (card.accumulatedAccount !== null) {
          <div>
            <dt>Tài khoản hao mòn</dt>
            <dd>{{ card.accumulatedAccount }}</dd>
          </div>
        }
        <div>
          <dt>Có từ</dt>
          <dd data-testid="card-source">
            @if (card.source; as source) {
              <mep-document-link [type]="source.type" [id]="source.id" />
            } @else {
              Số dư đầu kỳ
            }
          </dd>
        </div>
        @if (card.closedOn !== null) {
          <div>
            <dt>{{ meta.names.closedOn }}</dt>
            <dd><mep-date [value]="card.closedOn" /></dd>
          </div>
        }
        @if (card.disposalId !== null) {
          <div>
            <dt>Ghi giảm theo</dt>
            <dd><mep-document-link type="ASSET_DISPOSAL" [id]="card.disposalId" /></dd>
          </div>
        }
        @if (card.cancelledOn !== null) {
          <div>
            <dt>Ngày hủy</dt>
            <dd><mep-date [value]="card.cancelledOn" /></dd>
          </div>
        }
        @if (card.cancelDocId !== null) {
          <div>
            <dt>Hủy vì chứng từ đảo</dt>
            <dd><mep-document-link [type]="card.source?.type ?? meta.source.type" [id]="card.cancelDocId" /></dd>
          </div>
        }
      </dl>
    } @else if (store.error(); as error) {
      <p role="alert">
        Không mở được {{ meta.names.card }}. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
})
export class CardPage implements TracksUnsavedChanges {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly meta = inject(CARD);
  protected readonly store = inject(CardStore);
  private readonly session = inject(SessionStore);
  private readonly notifier = inject(Notifier);
  private readonly form = viewChild(CardEditForm);

  protected readonly statuses = CARD_STATUS;
  protected readonly disposalPath = `${DISPOSAL_PATH}/new`;
  protected readonly editing = signal(false);
  protected readonly title = computed(() => {
    const card = this.store.doc();
    return card === null ? capitalize(this.meta.names.card) : `${card.code} · ${card.name}`;
  });
  protected readonly disposalQuery = computed(() => ({ [this.meta.disposalParam]: this.id() }));
  protected readonly shownFields = computed(() => (this.editing() ? ['name', 'orgUnitId', 'expenseAccount'] : []));
  protected readonly canUpdate = computed(() => this.session.can(this.meta.updatePermission));
  protected readonly canDispose = computed(() => this.session.can(DISPOSAL_CREATE));

  constructor() {
    effect(() => {
      const id = this.id();
      untracked(() => {
        this.editing.set(false);
        this.store.load(id);
      });
    });
  }

  protected startEditing(): void {
    this.store.beginEdit();
    this.editing.set(true);
  }

  protected async stopEditing(): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.close();
    }
  }

  protected save(changes: CardChanges): void {
    this.store.save(changes, () => {
      this.form()?.markSaved();
      this.close();
      this.notifier.info({ title: 'Đã lưu' });
    });
  }

  private close(): void {
    this.editing.set(false);
    this.store.endEdit();
  }
}
