import type { DocumentApproval } from '@api/generated';
import { pageOf } from './forms';
import type { Screen } from './screen';

/** Trạng thái duyệt của một chứng từ đang chờ, người xem không duyệt được. */
export const approval = (extra: Partial<DocumentApproval> = {}): DocumentApproval => ({
  status: 'PENDING_APPROVAL',
  createdBy: 'u-khac',
  submittedBy: 'u-khac',
  submittedAt: '2026-12-28T01:00:00Z',
  currentLevel: 1,
  totalLevels: 1,
  levelRoleName: 'Giám đốc',
  canApprove: false,
  canReturn: false,
  blockedReason: null,
  exceptionAllowed: false,
  mfaRequired: false,
  ...extra,
});

/** Liên kết trên trang có đúng chữ này; `null` khi không có. */
export const linkTo = (screen: Screen, label: string): string | null =>
  Array.from(screen.root().querySelectorAll('a'))
    .find((a) => a.textContent.trim() === label)
    ?.getAttribute('href') ?? null;

/** Trả lời các lần tra đơn vị tính của một mặt hàng. */
export async function itemUnits(screen: Screen, itemId: string, baseUomId = 'cai'): Promise<void> {
  for (const target of screen.pending(`/api/items/${itemId}`)) {
    await screen.reply(target, { id: itemId, baseUomId });
  }
  for (const target of screen.pending(`/api/items/${itemId}/uom-conversions`)) {
    await screen.reply(target, pageOf([]));
  }
  await screen.nameLabels();
}
