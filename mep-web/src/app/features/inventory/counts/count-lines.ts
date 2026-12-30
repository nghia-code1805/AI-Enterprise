import type { StockCountLineView } from '@api/generated';
import { compare, subtract, sum } from '@shared/decimal/decimal';
import { formatQuantity } from '@shared/format';
import type { MepLineColumn } from '@ui';

/** Số dòng của mỗi trang khi đếm và khi xem. */
export const PAGE_SIZE = 100;

/** Phần của một dòng đủ để tính chênh lệch; dùng cho cả dòng đang nhập lẫn dòng của lõi. */
export interface Counted {
  systemQuantity: string | null;
  countedQuantity: string | null;
}

interface Spot {
  itemId: string | null;
  locationId: string | null;
  lotNo: string | null;
}

/** Chỗ để hàng của một dòng. Lõi đánh lại id dòng sau mỗi lần lưu, nên so trước với sau phải theo chỗ để. */
export const spotOf = ({ itemId, locationId, lotNo }: Spot): string =>
  `${itemId ?? ''}|${locationId ?? ''}|${lotNo ?? ''}`;

/** Số đếm trừ số hệ thống; `null` khi chưa đếm. */
export const differenceOf = ({ systemQuantity, countedQuantity }: Counted): string | null =>
  countedQuantity === null ? null : subtract(countedQuantity, systemQuantity ?? '0');

const isZero = (value: string): boolean => compare(value, '0') === 0;

export function isDifferent(line: Counted): boolean {
  const difference = differenceOf(line);
  return difference !== null && !isZero(difference);
}

function differenceText(line: Counted): string {
  const difference = differenceOf(line);
  if (difference === null) {
    return '';
  }
  if (isZero(difference)) {
    return 'Khớp';
  }
  return compare(difference, '0') > 0
    ? `Thừa ${formatQuantity(difference)}`
    : `Thiếu ${formatQuantity(subtract('0', difference))}`;
}

const counted = (line: Record<string, unknown>): Counted => line as unknown as Counted;

/**
 * Hai cột số hệ thống và chênh lệch. Dòng chưa đếm thì số hệ thống bị che (TK-269): thấy trước số có sẵn thì người đếm dễ ghi lại đúng số đó.
 */
export const comparisonColumns = (showAll: () => boolean): readonly MepLineColumn[] => [
  {
    field: 'systemQuantity',
    header: 'Hệ thống',
    kind: 'display',
    numeric: true,
    width: '6rem',
    text: (line) => {
      const { systemQuantity, countedQuantity } = counted(line);
      return systemQuantity === null
        ? '—'
        : countedQuantity === null && !showAll()
          ? '•••'
          : formatQuantity(systemQuantity);
    },
  },
  {
    field: 'difference',
    header: 'Chênh lệch',
    kind: 'display',
    numeric: true,
    width: '7rem',
    text: (line) => differenceText(counted(line)),
  },
];

/** Các mặt hàng mà biên bản ghi là kho không còn tồn: hàng thừa của chúng không có giá bình quân, phải nhập đơn giá. */
export function itemsOutOfStock(lines: readonly StockCountLineView[]): ReadonlySet<string> {
  const totals = new Map<string, string>();
  for (const { itemId, systemQuantity } of lines) {
    totals.set(itemId, sum([totals.get(itemId) ?? '0', systemQuantity]));
  }
  return new Set([...totals].filter(([, total]) => isZero(total)).map(([itemId]) => itemId));
}

/** Chỗ để hàng đã đếm mà tồn đổi sau lần chép trước, kèm câu nhắc. Dòng chưa đếm thì không nhắc: số hệ thống của nó đang được che. */
export function changedSince(
  before: readonly StockCountLineView[],
  after: readonly StockCountLineView[],
): ReadonlyMap<string, string> {
  const old = new Map(before.map((line) => [spotOf(line), line.systemQuantity]));
  const changed = new Map<string, string>();
  for (const line of after) {
    const previous = old.get(spotOf(line));
    if (previous !== undefined && line.countedQuantity !== null && compare(previous, line.systemQuantity) !== 0) {
      changed.set(
        spotOf(line),
        `Tồn chỗ này vừa đổi từ ${formatQuantity(previous)} thành ${formatQuantity(line.systemQuantity)}. Kiểm lại số đếm.`,
      );
    }
  }
  return changed;
}

/** Lỗi lõi trả về theo dòng (`lines[12].countedQuantity`) thành câu nhắc ở từng chỗ để hàng. */
export function problemsBySpot(
  lines: readonly StockCountLineView[],
  errors: readonly { field: string; message: string }[],
): ReadonlyMap<string, string> {
  const problems = new Map<string, string>();
  for (const { field, message } of errors) {
    const row = /^lines\[(\d+)\]/.exec(field)?.[1];
    const line = lines.find((_line, index) => String(index) === row);
    if (line !== undefined) {
      problems.set(spotOf(line), message);
    }
  }
  return problems;
}
