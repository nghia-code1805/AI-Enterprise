import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import type { DocumentHistoryEntry } from '@api/generated';
import { Timeline } from 'primeng/timeline';
import { MepDate } from '../date/mep-date';
import { MepRef } from '../ref/mep-ref';

const ACTION_LABELS: Readonly<Record<DocumentHistoryEntry['action'], string>> = {
  EDIT: 'Sửa',
  SUBMIT: 'Gửi duyệt',
  APPROVE: 'Đã duyệt',
  RETURN: 'Trả về Nháp',
};

const UNKNOWN_ACTION = 'Không rõ';

interface HistoryView {
  action: string;
  level: number | null;
  actorId: string;
  occurredAt: string;
  comment: string | null;
  exception: boolean;
}

/** Bỏ cột trống mà `p-timeline` chừa ở phía đối diện nội dung: nó đẩy trục ra giữa trang. */
const TIMELINE_PARTS = { eventOpposite: { style: { display: 'none' } } };

/**
 * Bỏ các dòng "Sửa" ghi lúc chứng từ không còn là nháp: người dùng không sửa được lúc đó, đấy là số liệu do chính lần gửi hay lần duyệt
 * ghi xuống (thuế, hạn mức, số chứng từ). Để lại thì người đọc tưởng chứng từ bị sửa sau khi gửi.
 */
function withoutOwnWrites(entries: readonly DocumentHistoryEntry[]): DocumentHistoryEntry[] {
  let draft = true;
  return entries.filter(({ action }) => {
    if (action === 'EDIT') {
      return draft;
    }
    draft = action === 'RETURN';
    return true;
  });
}

/**
 * Lịch sử của một chứng từ (`GET …/history`): `<mep-approval-history [entries]="history()" />`, mỗi dòng là một mốc trên trục thời
 * gian (`p-timeline`): việc đã làm, cấp duyệt, người làm, thời điểm (giờ Việt Nam) và ý kiến. Giữ nguyên thứ tự máy chủ trả về. Ý
 * kiến hiện bằng nội suy (văn bản thuần, xuống dòng được giữ). Việc lạ (lõi mới hơn giao diện) hiện "Không rõ". Lần duyệt dùng ngoại
 * lệ tách nhiệm có ghi rõ.
 */
@Component({
  selector: 'mep-approval-history',
  imports: [Timeline, MepDate, MepRef],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="mep-history" aria-label="Lịch sử duyệt">
      @if (views().length === 0) {
        <p class="mep-history-empty">Chưa có lịch sử duyệt</p>
      } @else {
        <p-timeline [value]="views()" align="left" [pt]="timelineParts">
          <ng-template #content let-item>
            <div class="mep-history-item">
              <div class="mep-history-title">
                <strong>{{ item.action }}</strong>
                @if (item.level !== null) {
                  <span class="mep-history-step">Cấp {{ item.level }}</span>
                }
                @if (item.exception) {
                  <span class="mep-history-step">Ngoại lệ tách nhiệm</span>
                }
              </div>
              <div class="mep-history-meta">
                <mep-ref kind="USER" [id]="item.actorId" /> ·
                <mep-date [value]="item.occurredAt" mode="datetime" />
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
  readonly entries = input<readonly DocumentHistoryEntry[] | null | undefined>();

  protected readonly timelineParts = TIMELINE_PARTS;

  protected readonly views = computed<HistoryView[]>(() =>
    withoutOwnWrites(this.entries() ?? []).map((entry) => ({
      action: Object.hasOwn(ACTION_LABELS, entry.action) ? ACTION_LABELS[entry.action] : UNKNOWN_ACTION,
      level: entry.levelNo,
      actorId: entry.actorId,
      occurredAt: entry.occurredAt,
      comment: entry.comment,
      exception: entry.separationException,
    })),
  );
}
