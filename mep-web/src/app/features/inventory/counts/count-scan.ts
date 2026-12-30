import type { FormGroup } from '@angular/forms';
import type { ScanMatch } from '@api/generated';
import { sum } from '@shared/decimal/decimal';
import { refused, ScanAnswer, scanName } from '../common/scan-box';

/** Chỗ để hàng của một dòng đang đếm. */
type SpotLine = FormGroup & {
  getRawValue(): { itemId: string | null; locationId: string | null; lotNo: string | null };
};

/**
 * Dòng của danh sách mà mã vừa quét nói tới; `null` là hàng không có trong danh sách. Hàng nằm ở nhiều ô, nhiều lô thì không đoán: người đếm
 * quét tem ô (rồi tem lô) trước.
 */
export function countedLine<L extends SpotLine>(
  lines: readonly L[],
  match: ScanMatch,
  bin: string | null,
): L | ScanAnswer | null {
  const found = lines.filter((line) => {
    const { itemId, locationId, lotNo } = line.getRawValue();
    return (
      itemId === match.itemId && (bin === null || locationId === bin) && (match.lotNo === null || lotNo === match.lotNo)
    );
  });
  const [only] = found;
  if (only === undefined || found.length === 1) {
    return only ?? null;
  }
  const places = new Set(found.map((line) => line.getRawValue().locationId));
  return refused(
    places.size > 1
      ? `${scanName(match)} nằm ở ${String(places.size)} chỗ. Quét tem ô trước; hàng chưa xếp ô thì nhập số bằng tay.`
      : `${scanName(match)} có ${String(found.length)} lô ở đây. Quét tem lô thay cho tem hàng.`,
  );
}

export const plus = (value: string | null, step: string): string => sum([value ?? '0', step]);
