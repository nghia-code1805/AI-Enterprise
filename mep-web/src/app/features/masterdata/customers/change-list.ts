import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import type { CreditLimitChangeStatus, IdentityChangeStatus } from '@api/generated';
import { SessionStore } from '@core/session';
import { MepDate, MepRef, MepTag } from '@ui';
import type { ChangeDecision } from './change-decider';
import { CHANGE_STATUS } from './customer-status';

/** Một đề nghị, dạng chung cho hai loại. */
export interface ChangeRow {
  id: string;
  status: CreditLimitChangeStatus | IdentityChangeStatus;
  requestedBy: string | null;
  requestedAt: string | null;
  reason: string;
  decidedBy: string | null;
  decidedAt: string | null;
  decisionNote: string | null;
  /** Những gì đổi, chữ đã định dạng. */
  facts: readonly { label: string; before: string; after: string }[];
}

/** Danh sách đề nghị, mới nhất trước, kèm nút xử lý cho đề nghị đang chờ. */
@Component({
  selector: 'mep-change-list',
  imports: [MepDate, MepRef, MepTag],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @for (change of changes(); track change.id) {
      <article class="mep-change">
        <mep-tag [label]="statuses[change.status].label" [tone]="statuses[change.status].tone" />
        <dl class="mep-facts">
          @for (fact of change.facts; track fact.label) {
            <div>
              <dt>{{ fact.label }}</dt>
              <dd>
                {{ fact.before }} → <strong>{{ fact.after }}</strong>
              </dd>
            </div>
          }
          <div>
            <dt>Lý do</dt>
            <dd>{{ change.reason }}</dd>
          </div>
          <div>
            <dt>Người đề nghị</dt>
            <dd>
              <mep-ref kind="USER" [id]="change.requestedBy" />,
              <mep-date [value]="change.requestedAt" mode="datetime" />
            </dd>
          </div>
          @if (change.decidedAt !== null) {
            <div>
              <dt>Người xử lý</dt>
              <dd>
                <mep-ref kind="USER" [id]="change.decidedBy" />,
                <mep-date [value]="change.decidedAt" mode="datetime" />
              </dd>
            </div>
          }
          @if (change.decisionNote !== null) {
            <div>
              <dt>Ý kiến</dt>
              <dd>{{ change.decisionNote }}</dd>
            </div>
          }
        </dl>
        @if (change.status === 'PENDING') {
          @if (change.requestedBy === me()) {
            <p class="mep-note">Đề nghị của bạn cần một người khác duyệt.</p>
            @if (canRequest()) {
              <button
                type="button"
                class="mep-button mep-button-secondary"
                [disabled]="busy()"
                (click)="decide.emit({ id: change.id, decision: 'cancel' })"
              >
                Hủy đề nghị
              </button>
            }
          } @else if (canApprove()) {
            <div class="mep-form-actions">
              <button
                type="button"
                class="mep-button"
                [disabled]="busy()"
                (click)="decide.emit({ id: change.id, decision: 'approve' })"
              >
                Duyệt
              </button>
              <button
                type="button"
                class="mep-button mep-button-danger"
                [disabled]="busy()"
                (click)="decide.emit({ id: change.id, decision: 'reject' })"
              >
                Từ chối
              </button>
            </div>
          }
        }
      </article>
    } @empty {
      @if (loading()) {
        <p role="status">Đang tải…</p>
      } @else if (error(); as text) {
        <p role="alert">
          Không tải được các đề nghị. {{ text }}
          <button type="button" class="mep-link-button" (click)="retry.emit()">Thử lại</button>
        </p>
      } @else {
        <p>Chưa có đề nghị nào.</p>
      }
    }
  `,
  styles: `
    .mep-change {
      padding: 0.75rem 0;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
    }
  `,
})
export class ChangeList {
  readonly changes = input.required<readonly ChangeRow[]>();
  readonly loading = input(false);
  readonly error = input<string | null>(null);
  readonly busy = input(false);
  readonly canApprove = input(false);
  readonly canRequest = input(false);
  readonly decide = output<{ id: string; decision: ChangeDecision }>();
  readonly retry = output();

  private readonly session = inject(SessionStore);
  protected readonly me = computed(() => this.session.me()?.userId ?? null);
  protected readonly statuses = CHANGE_STATUS;
}
