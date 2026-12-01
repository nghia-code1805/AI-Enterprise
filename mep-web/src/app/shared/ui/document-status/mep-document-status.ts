import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { DOCUMENT_STATUS_LABELS, DocumentStatus, isDocumentStatus } from '@shared/document';
import { Tag } from 'primeng/tag';
import type { TagSeverity } from 'primeng/types/tag';

/**
 * Màu của nhãn theo trạng thái chứng từ: Nháp xám (`secondary`), Chờ duyệt vàng (`warn`), Đã duyệt xanh dương
 * (`info`), Đã ghi sổ xanh lá (`success`). Nhãn luôn có chữ, không chỉ dựa vào màu.
 */
export const DOCUMENT_STATUS_SEVERITY: Readonly<Record<DocumentStatus, TagSeverity>> = {
  DRAFT: 'secondary',
  PENDING_APPROVAL: 'warn',
  APPROVED: 'info',
  POSTED: 'success',
};

const UNKNOWN = { label: 'Không rõ', severity: 'contrast' as TagSeverity };

/**
 * Nhãn trạng thái chứng từ: `<mep-document-status [status]="doc.status" />`. Trạng thái lạ (máy chủ mới hơn giao
 * diện), `null`, `undefined` hiện "Không rõ" thay vì ném lỗi; tra bảng chỉ sau khi `isDocumentStatus` xác nhận, nên
 * `'__proto__'`, `'constructor'` không lọt vào.
 */
@Component({
  selector: 'mep-document-status',
  imports: [Tag],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<p-tag [value]="view().label" [severity]="view().severity" />`,
})
export class MepDocumentStatus {
  readonly status = input<string | null | undefined>();

  protected readonly view = computed(() => {
    const status = this.status();
    return isDocumentStatus(status)
      ? { label: DOCUMENT_STATUS_LABELS[status], severity: DOCUMENT_STATUS_SEVERITY[status] }
      : UNKNOWN;
  });
}
