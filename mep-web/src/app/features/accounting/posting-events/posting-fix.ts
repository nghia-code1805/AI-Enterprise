import type { PostingEventView } from '@api/generated';

/** Chỗ sửa của một sự kiện chưa vào sổ. `link` là `null` khi việc đó không làm ở trang nào của người xem. */
export interface PostingFix {
  text: string;
  link: { label: string; path: string; query?: Record<string, string> } | null;
}

/** Quyền của người xem, để không mời mở trang mà người đó không vào được. */
export type Can = (permission: string) => boolean;

type FixOf = (event: PostingEventView, can: Can) => PostingFix;

const openRule: FixOf = ({ postingRuleId }, can) => ({
  text: 'Sửa quy tắc hạch toán của loại sự kiện này, hoặc sửa thông tin mà quy tắc đọc.',
  link:
    postingRuleId !== null && can('accounting.posting-rule:read')
      ? { label: 'Mở quy tắc', path: `/accounting/posting-rules/${postingRuleId}` }
      : null,
});

const FIXES: Readonly<Record<string, FixOf>> = {
  'MEP-ACC-POSTING-RULE-NOT-FOUND': ({ eventCode, docDate }, can) => ({
    text: 'Thêm quy tắc hạch toán có hiệu lực không sau ngày chứng từ. Việc này của kế toán trưởng.',
    link: can('accounting.posting-rule:create')
      ? {
          label: 'Thêm quy tắc',
          path: '/accounting/posting-rules/new',
          query: { eventCode, ...(docDate === null ? {} : { effectiveFrom: docDate }) },
        }
      : null,
  }),
  'MEP-ACC-PERIOD-NOT-OPEN': () => ({
    text: 'Kỳ kế toán của ngày chứng từ chưa mở hoặc đã khóa: kế toán trưởng mở kỳ đó.',
    link: null,
  }),
  'MEP-ACC-ACCOUNT-NOT-POSTABLE': (event, can) => {
    const rule = openRule(event, can);
    return {
      text: 'Quy tắc đang trỏ vào tài khoản đã ngừng dùng, hoặc tài khoản đã có cấp dưới. Đổi tài khoản trên quy tắc, hoặc trên quỹ nếu là tài khoản tiền.',
      link: rule.link,
    };
  },
  'MEP-ACC-POSTING-FIELD-INVALID': openRule,
  'MEP-ACC-UNBALANCED': openRule,
  'MEP-ACC-PARTNER-REQUIRED': openRule,
  'MEP-ACC-PRODUCTION-ORDER-INVALID': openRule,
  'MEP-ACC-REVERSAL-BLOCKED': (_event, can) => ({
    text: 'Hủy lần khớp công nợ đang giữ chứng từ gốc, hoặc hạch toán chứng từ gốc trước.',
    link: can('accounting.open-item:read')
      ? { label: 'Mở các lần khớp', path: '/accounting/open-items', query: { tab: 'clearings' } }
      : null,
  }),
  'MEP-ACC-ENTRY-BEFORE-OPENING': () => ({
    text: 'Chứng từ có ngày trước ngày chuyển sang hệ thống này nên số của nó đã nằm trong số dư đầu kỳ. Kiểm lại, đúng vậy thì bỏ qua.',
    link: null,
  }),
};

export function fixOf(event: PostingEventView, can: Can): PostingFix | null {
  const fix = event.errorCode !== null && Object.hasOwn(FIXES, event.errorCode) ? FIXES[event.errorCode] : undefined;
  return fix === undefined ? null : fix(event, can);
}
