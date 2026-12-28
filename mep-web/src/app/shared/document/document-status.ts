/**
 * Trạng thái của một chứng từ: Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ (mục 12.2 của đặc tả, ADR 0017).
 *
 * Danh sách giá trị cần có lúc chạy (nhãn, kiểm giá trị lạ) nên viết ở đây chứ không chỉ dùng kiểu sinh ra; `contract.spec.ts` kiểm
 * hai bên khớp nhau.
 */
export const DOCUMENT_STATUSES = ['DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED'] as const;

export type DocumentStatus = (typeof DOCUMENT_STATUSES)[number];

/** Tên tiếng Việt của trạng thái (khớp `DocumentStatus.label()` ở lõi và `docs/thuat-ngu.md`). */
export const DOCUMENT_STATUS_LABELS: Readonly<Record<DocumentStatus, string>> = {
  DRAFT: 'Nháp',
  PENDING_APPROVAL: 'Chờ duyệt',
  APPROVED: 'Đã duyệt',
  POSTED: 'Đã ghi sổ',
};

export function documentStatusLabel(status: DocumentStatus): string {
  return DOCUMENT_STATUS_LABELS[status];
}

/** Giá trị lạ từ máy chủ (module mới hơn giao diện) không được lọt vào chỗ cần `DocumentStatus`. */
export function isDocumentStatus(value: unknown): value is DocumentStatus {
  return typeof value === 'string' && (DOCUMENT_STATUSES as readonly string[]).includes(value);
}
