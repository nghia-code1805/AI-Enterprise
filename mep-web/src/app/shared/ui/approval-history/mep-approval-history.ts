import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import type { ApprovalDecision, ApprovalHistoryEntry } from '@shared/document';
import { Timeline } from 'primeng/timeline';
import { MepDate } from '../date/mep-date';

const DECISION_LABELS: Readonly<Record<ApprovalDecision, string>> = {
  SUBMITTED: 'Gửi duyệt',
  APPROVED: 'Đã duyệt',
  RETURNED: 'Trả về Nháp',
};

const UNKNOWN_DECISION = 'Không rõ';
const UNKNOWN_ACTOR = 'Người dùng không xác định';

interface HistoryView {
  id: string;
  decision: string;
  step: number;
  actor: string;
  decidedAt: string;
  comment: string | null;
}

/**
 * Lịch sử duyệt của một chứng từ: `<mep-approval-history [entries]="history()" />`, mỗi dòng là một mốc trên trục thời
 * gian (`p-timeline`): quyết định, cấp duyệt, người thực hiện, thời điểm (giờ Việt Nam) và ý kiến. Giữ nguyên thứ tự
 * máy chủ trả về. Tên người và ý kiến hiện bằng nội suy (văn bản thuần, xuống dòng được giữ). Quyết định lạ (lõi mới
 * hơn giao diện) hiện "Không rõ"; không tra được tên người hiện "Người dùng không xác định" chứ không lộ UUID.
 *
 * `ApprovalHistoryEntry` là kiểu tạm thời (quyết định 8 của ADR 0018) đến khi GĐ 0 có bảng luồng duyệt.
 */
@Component({
  selector: 'mep-approval-history',
  imports: [Timeline, MepDate],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="mep-history" aria-label="Lịch sử duyệt">
      @if (views().length === 0) {
        <p class="mep-history-empty">Chưa có lịch sử duyệt</p>
      } @else {
        <p-timeline [value]="views()" align="left">
          <ng-template #content let-item>
            <div class="mep-history-item">
              <div class="mep-history-title">
                <strong>{{ item.decision }}</strong>
                <span class="mep-history-step">Cấp {{ item.step }}</span>
              </div>
              <div class="mep-history-meta">
                {{ item.actor }} · <mep-date [value]="item.decidedAt" mode="datetime" />
              </div>
              @if (item.comment) {
                <p class="mep-history-comment">{{ item.comment }}</p>
              }
            </div>
          </ng-template>
        </p-timeline>
      }
    </section>
  `,
  styles: `
    .mep-history-empty,
    .mep-history-meta,
    .mep-history-step {
      color: var(--p-text-muted-color, #64748b);
    }
    .mep-history-step {
      margin-left: 0.5rem;
      font-size: 0.875rem;
    }
    .mep-history-item {
      padding-bottom: 1rem;
    }
    .mep-history-comment {
      margin: 0.25rem 0 0;
      white-space: pre-line;
    }
  `,
})
export class MepApprovalHistory {
  readonly entries = input<readonly ApprovalHistoryEntry[] | null | undefined>();

  protected readonly views = computed<HistoryView[]>(() =>
    (this.entries() ?? []).map((entry) => ({
      id: entry.id,
      decision: Object.hasOwn(DECISION_LABELS, entry.decision) ? DECISION_LABELS[entry.decision] : UNKNOWN_DECISION,
      step: entry.step,
      actor: entry.actorName ?? UNKNOWN_ACTOR,
      decidedAt: entry.decidedAt,
      comment: entry.comment,
    })),
  );
}
