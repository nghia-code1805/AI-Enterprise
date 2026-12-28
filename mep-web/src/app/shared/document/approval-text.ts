import type { ApprovalBlocker, DocumentApproval } from '@api/generated';

const BLOCKED: Readonly<Partial<Record<ApprovalBlocker, string>>> = {
  SELF: 'Bạn lập chứng từ này nên cần một người khác duyệt.',
  EDITED: 'Bạn đã sửa chứng từ này nên cần một người khác duyệt.',
  SUBMITTED: 'Bạn đã gửi duyệt chứng từ này nên cần một người khác duyệt.',
  RETURNED: 'Bạn từng trả chứng từ này về nháp nên cần một người khác duyệt.',
  OTHER_LEVEL: 'Bạn đã duyệt một cấp khác của chứng từ này nên cấp này cần một người khác.',
  SCOPE: 'Chứng từ thuộc đơn vị nằm ngoài phạm vi duyệt của bạn.',
  FLOW_MISSING: 'Chưa có luồng duyệt nào khớp chứng từ này. Hãy báo quản trị doanh nghiệp.',
};

/** Đang chờ ai: `Đang chờ cấp 1/2: Trưởng phòng kinh doanh`. */
export function waitingText(approval: DocumentApproval): string {
  const { currentLevel, totalLevels, levelRoleName } = approval;
  const level =
    currentLevel === null || totalLevels === null || totalLevels <= 1
      ? 'Đang chờ duyệt'
      : `Đang chờ cấp ${String(currentLevel)}/${String(totalLevels)}`;
  return levelRoleName === null ? level : `${level}: ${levelRoleName}`;
}

/**
 * Vì sao người xem không duyệt được, hoặc `null` khi duyệt được. Thiếu quyền hay không giữ vai trò của cấp đang chờ thì cũng là `null`:
 * dòng "Đang chờ …" đã nói ai phải duyệt.
 */
export function blockedText(approval: DocumentApproval): string | null {
  return approval.blockedReason === null ? null : (BLOCKED[approval.blockedReason] ?? null);
}
