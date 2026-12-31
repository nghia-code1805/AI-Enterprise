import { ChangeDetectionStrategy, Component, computed, effect, inject, input, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { MfaGate, SessionStore } from '@core/session';
import { workLink } from '@shared/document';
import { askThen } from '@shared/notify/ask-then';
import { Notifier } from '@shared/notify/notifier';
import { MepDate, MepPageHeader, MepProblemNote, MepTag } from '@ui';
import { eventName } from '../common/names';
import { fixOf } from './posting-fix';
import { EVENT_STATUS, PostingEventStore } from './posting-event.store';
import { documentText } from './posting-events-page';

/** Một sự kiện hạch toán: vì sao chưa vào sổ, sửa ở đâu, chạy lại hoặc bỏ qua. */
@Component({
  selector: 'mep-posting-event-page',
  imports: [MepDate, MepPageHeader, MepProblemNote, MepTag, RouterLink],
  providers: [PostingEventStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let event = store.doc();
    <mep-page-header
      backLink="/accounting/posting-events"
      backLabel="Hạch toán lỗi"
      [title]="event === null ? 'Sự kiện hạch toán' : nameOf(event)"
    >
      @if (event !== null) {
        <mep-tag status [label]="statuses[event.status].label" [tone]="statuses[event.status].tone" />
      }
      <ng-container actions>
        @if (event?.status === 'ERROR') {
          @if (canIgnore()) {
            <button type="button" class="mep-button mep-button-secondary" [disabled]="!store.idle()" (click)="ignore()">
              Bỏ qua
            </button>
          }
          @if (canRetry()) {
            <button type="button" class="mep-button" [disabled]="!store.idle()" (click)="retry()">
              {{ store.transitioning() ? 'Đang chạy…' : 'Chạy lại' }}
            </button>
          }
        }
      </ng-container>
      <mep-problem-note [error]="store.error()" />
    </mep-page-header>
    @if (event !== null) {
      @if (event.status === 'ERROR') {
        <div class="mep-note" data-testid="posting-error">
          <p><strong>Vì sao chưa vào sổ:</strong> {{ event.errorDetail }}</p>
          @if (fix(); as advice) {
            <p>
              <strong>Sửa ở đâu:</strong> {{ advice.text }}
              @if (advice.link; as link) {
                <a [routerLink]="link.path" [queryParams]="link.query ?? null">{{ link.label }}</a>
              }
            </p>
          }
        </div>
      }
      <dl class="mep-facts">
        <div>
          <dt>Nội dung</dt>
          <dd>{{ eventText() }}</dd>
        </div>
        <div>
          <dt>Chứng từ</dt>
          <dd>
            @if (document(); as link) {
              <a [routerLink]="link.path" [queryParams]="link.query">{{ nameOf(event) }}</a>
            } @else {
              {{ nameOf(event) }}
            }
          </dd>
        </div>
        <div>
          <dt>Ngày chứng từ</dt>
          <dd><mep-date [value]="event.docDate" /></dd>
        </div>
        <div>
          <dt>Nhận lúc</dt>
          <dd><mep-date [value]="event.createdAt" mode="datetime" /></dd>
        </div>
        <div>
          <dt>Số lần chạy</dt>
          <dd>{{ event.attempts }}</dd>
        </div>
        @if (event.postingRuleId !== null && seesRules()) {
          <div>
            <dt>Quy tắc đã dùng</dt>
            <dd><a [routerLink]="'/accounting/posting-rules/' + event.postingRuleId">Mở quy tắc</a></dd>
          </div>
        }
        @if (event.journalEntryId !== null && seesLedger()) {
          <div>
            <dt>Bút toán</dt>
            <dd><a [routerLink]="'/accounting/entries/' + event.journalEntryId">Mở bút toán</a></dd>
          </div>
        }
        @if (event.ignoreReason !== null) {
          <div>
            <dt>Lý do bỏ qua</dt>
            <dd>{{ event.ignoreReason }}</dd>
          </div>
        }
      </dl>
      <details>
        <summary>Nội dung phân hệ nguồn gửi sang (để đối chiếu với quy tắc)</summary>
        <pre>{{ payload() }}</pre>
      </details>
    } @else if (store.error() !== null) {
      <p>
        Không mở được sự kiện này.
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
  styles: `
    pre {
      max-height: 24rem;
      overflow: auto;
    }
  `,
})
export class PostingEventPage {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();

  protected readonly store = inject(PostingEventStore);
  private readonly session = inject(SessionStore);
  private readonly mfa = inject(MfaGate);
  private readonly notifier = inject(Notifier);

  protected readonly statuses = EVENT_STATUS;
  protected readonly nameOf = documentText;
  protected readonly eventText = computed(() => {
    const code = this.store.doc()?.eventCode ?? '';
    return eventName(code) === code ? code : `${eventName(code)} (${code})`;
  });
  protected readonly fix = computed(() => {
    const event = this.store.doc();
    return event === null ? null : fixOf(event, (permission) => this.session.can(permission));
  });
  protected readonly document = computed(() => {
    const event = this.store.doc();
    return event === null || event.documentType === null || event.documentId === null
      ? null
      : workLink({ type: event.documentType, id: event.documentId, party: null });
  });
  protected readonly payload = computed(() => JSON.stringify(this.store.doc()?.payload ?? null, null, 2));
  protected readonly canRetry = computed(() => this.session.can('accounting.posting-event:post'));
  protected readonly canIgnore = computed(() => this.session.can('accounting.posting-event:cancel'));
  protected readonly seesRules = computed(() => this.session.can('accounting.posting-rule:read'));
  protected readonly seesLedger = computed(() => this.session.canEverywhere('accounting.journal:read'));

  constructor() {
    effect(() => {
      const id = this.id();
      untracked(() => this.store.load(id));
    });
  }

  protected retry(): void {
    this.store.transition('retry', {}, ({ body }) =>
      this.notifier.info(
        body.status === 'POSTED'
          ? { title: 'Đã vào sổ' }
          : { title: 'Vẫn chưa vào sổ được', detail: 'Xem lý do mới trên trang.' },
      ),
    );
  }

  protected async ignore(): Promise<void> {
    if (!(await this.mfa.ensure('accounting.posting-event:cancel'))) {
      return;
    }
    askThen(
      this.notifier,
      {
        title: 'Bỏ qua, không ghi sổ chứng từ này?',
        message:
          'Chứng từ sẽ không bao giờ có bút toán và không lấy lại được. Chỉ dùng khi đã ghi sổ bằng phiếu kế toán, hoặc số đã nằm trong số dư đầu kỳ.',
        acceptLabel: 'Bỏ qua',
        danger: true,
        comment: { label: 'Lý do', required: true, minLength: 10 },
      },
      this.store.doc,
      () => this.store.idle(),
      ({ comment }) => this.store.transition('ignore', { comment }, () => this.notifier.info({ title: 'Đã bỏ qua' })),
    );
  }
}
