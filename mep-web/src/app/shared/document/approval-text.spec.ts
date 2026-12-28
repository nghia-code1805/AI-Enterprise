import type { ApprovalBlocker, DocumentApproval } from '@api/generated';
import { blockedText, waitingText } from './approval-text';

function approval(change: Partial<DocumentApproval>): DocumentApproval {
  return {
    blockedReason: null,
    canApprove: false,
    canReturn: false,
    createdBy: 'u1',
    currentLevel: 1,
    exceptionAllowed: false,
    levelRoleName: 'Trưởng phòng kinh doanh',
    mfaRequired: false,
    status: 'PENDING_APPROVAL',
    submittedAt: null,
    submittedBy: null,
    totalLevels: 1,
    ...change,
  };
}

describe('câu trạng thái duyệt', () => {
  it('một cấp thì nói vai trò, nhiều cấp thì nói cấp mấy trên mấy', () => {
    expect(waitingText(approval({}))).toBe('Đang chờ duyệt: Trưởng phòng kinh doanh');
    expect(waitingText(approval({ currentLevel: 2, totalLevels: 2, levelRoleName: 'Giám đốc' }))).toBe(
      'Đang chờ cấp 2/2: Giám đốc',
    );
  });

  it('không có luồng cấu hình hay chưa biết cấp thì không bịa vai trò', () => {
    expect(waitingText(approval({ levelRoleName: null }))).toBe('Đang chờ duyệt');
    expect(waitingText(approval({ currentLevel: null, totalLevels: null, levelRoleName: null }))).toBe(
      'Đang chờ duyệt',
    );
  });

  it.each<[ApprovalBlocker, string]>([
    ['SELF', 'Bạn lập'],
    ['EDITED', 'Bạn đã sửa'],
    ['SUBMITTED', 'Bạn đã gửi duyệt'],
    ['RETURNED', 'Bạn từng trả'],
    ['OTHER_LEVEL', 'Bạn đã duyệt một cấp khác'],
    ['SCOPE', 'ngoài phạm vi duyệt'],
    ['FLOW_MISSING', 'Chưa có luồng duyệt'],
  ])('%s: nói rõ vì sao người xem không duyệt được', (reason, text) => {
    expect(blockedText(approval({ blockedReason: reason }))).toContain(text);
  });

  it('duyệt được thì không có câu nào', () => {
    expect(blockedText(approval({ canApprove: true }))).toBeNull();
  });
});
