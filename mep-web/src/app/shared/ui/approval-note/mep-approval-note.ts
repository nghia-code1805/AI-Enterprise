import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import type { DocumentApproval } from '@api/generated';
import { blockedText, waitingText } from '@shared/document';
import { MepDate } from '../date/mep-date';
import { MepRef } from '../ref/mep-ref';

/**
 * Dòng dưới tiêu đề của chứng từ đang chờ duyệt: ai gửi, lúc nào, đang chờ cấp nào, và vì sao người xem không duyệt được (TK-220):
 * `<mep-approval-note [approval]="desk.approval()" />`. Không chờ duyệt (`null`) thì không hiện gì.
 */
@Component({
  selector: 'mep-approval-note',
  imports: [MepDate, MepRef],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (approval(); as approval) {
      <p class="mep-approval-line">
        <mep-ref kind="USER" [id]="approval.submittedBy ?? approval.createdBy" /> gửi duyệt
        @if (approval.submittedAt) {
          <mep-date [value]="approval.submittedAt" mode="datetime" />
        }
        · {{ waiting() }}
      </p>
      @if (blocked(); as reason) {
        <p class="mep-note" data-testid="approve-blocked">{{ reason }}</p>
      }
    }
  `,
  styles: `
    .mep-approval-line {
      margin: 0.25rem 0 0;
      color: var(--p-text-muted-color, #64748b);
    }
  `,
})
export class MepApprovalNote {
  readonly approval = input.required<DocumentApproval | null>();

  protected readonly waiting = computed(() => {
    const approval = this.approval();
    return approval === null ? '' : waitingText(approval);
  });
  protected readonly blocked = computed(() => {
    const approval = this.approval();
    return approval === null ? null : blockedText(approval);
  });
}
