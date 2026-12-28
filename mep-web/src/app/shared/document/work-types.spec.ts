import type { ApprovalBlocker, DocumentApproval } from '@api/generated';
import { blockedText, waitingText } from './approval-text';
import { workLink, workTypeLabel } from './work-types';

const approval = (extra: Partial<DocumentApproval> = {}): DocumentApproval => ({
  status: 'PENDING_APPROVAL',
  createdBy: 'u1',
  submittedBy: 'u1',
  submittedAt: '2026-12-28T01:00:00Z',
  currentLevel: 1,
  totalLevels: 1,
  levelRoleName: null,
  canApprove: true,
  canReturn: true,
  blockedReason: null,
  exceptionAllowed: false,
  mfaRequired: false,
  ...extra,
});

describe('loại việc', () => {
  it('chứng từ có màn hình thì có địa chỉ; chưa có thì null; loại lạ hiện nguyên mã', () => {
    expect(workLink({ type: 'SALES_ORDER', id: 'd1', party: null })).toEqual({ path: '/sales/orders/d1' });
    expect(workLink({ type: 'PAYMENT', id: 'p1', party: null })).toBeNull();
    expect(workTypeLabel('LOAI_MOI')).toBe('LOAI_MOI');
    expect(workLink({ type: 'constructor', id: 'x', party: null })).toBeNull();
  });

  it('việc của danh mục dẫn tới đúng thẻ của khách hàng, không phải id của đề nghị', () => {
    const party = { kind: 'CUSTOMER', id: 'k1' };
    expect(workLink({ type: 'CUSTOMER_CREDIT_LIMIT_CHANGE', id: 'dn1', party })).toEqual({
      path: '/masterdata/customers/k1',
      query: { tab: 'credit' },
    });
    expect(workLink({ type: 'PARTNER_IDENTITY_CHANGE', id: 'dn2', party: { kind: 'SUPPLIER', id: 'n1' } })).toBeNull();
  });
});

describe('câu chữ của trạng thái duyệt', () => {
  it('nói đang chờ cấp nào, vai trò nào', () => {
    expect(waitingText(approval())).toBe('Đang chờ duyệt');
    expect(waitingText(approval({ currentLevel: 1, totalLevels: 2, levelRoleName: 'Giám đốc' }))).toBe(
      'Đang chờ cấp 1/2: Giám đốc',
    );
  });

  it.each<[ApprovalBlocker, boolean]>([
    ['SELF', true],
    ['EDITED', true],
    ['SUBMITTED', true],
    ['RETURNED', true],
    ['OTHER_LEVEL', true],
    ['SCOPE', true],
    ['FLOW_MISSING', true],
    ['PERMISSION', false],
    ['ROLE', false],
  ])('lý do %s: có câu giải thích riêng = %s', (reason, explained) => {
    expect(blockedText(approval({ canApprove: false, blockedReason: reason })) !== null).toBe(explained);
  });
});
