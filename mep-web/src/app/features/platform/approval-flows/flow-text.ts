import type { ApprovalFlowType, FlowSummary, FlowWarning } from '@api/generated';
import { compare } from '@shared/decimal/decimal';
import { formatVnd } from '@shared/format';

/** Sau mỗi lần đổi luồng: lõi chọn luồng ở từng lần duyệt, không giữ luồng của lúc gửi duyệt. */
export const FLOW_EFFECT_NOTE = 'Áp dụng cho cả chứng từ đang chờ duyệt, từ lần duyệt kế tiếp.';

/** Khoảng giá trị thành câu: `Từ 50.000.000 đ đến dưới 200.000.000 đ`. Cận trên không tính vào khoảng. */
export function rangeText(min: string | null, max: string | null): string {
  const from = min === null || compare(min, '0') === 0 ? null : `${formatVnd(min)} đ`;
  const to = max === null ? null : `${formatVnd(max)} đ`;
  if (from === null) {
    return to === null ? 'Mọi giá trị' : `Dưới ${to}`;
  }
  return to === null ? `Từ ${from} trở lên` : `Từ ${from} đến dưới ${to}`;
}

/** Một câu cảnh báo; tên vai trò (nếu có) đứng giữa `before` và `after` vì phải tra riêng. */
export interface WarningText {
  before: string;
  roleId: string | null;
  after: string;
}

/** Cảnh báo của lõi nói thành hậu quả: chứng từ sẽ ra sao nếu để vậy. */
export function warningText(
  { problem, flowId, levelNo, roleId, from, to }: FlowWarning,
  type: Pick<ApprovalFlowType, 'hasAmount' | 'required'>,
  flows: readonly FlowSummary[],
): WarningText {
  const flow = flows.find(({ id }) => id === flowId);
  const name = `“${flow?.name ?? '…'}”`;
  const level = `Cấp ${String(levelNo ?? 1)} của ${name}: `;
  const plain = (before: string): WarningText => ({ before, roleId: null, after: '' });
  const unmatched = type.required
    ? 'nên không gửi duyệt được'
    : 'nên chỉ cần một người có quyền duyệt là xong, không qua các cấp đã đặt';
  switch (problem) {
    case 'FLOW_REQUIRED':
      return plain('Chưa có luồng nào đang dùng nên không gửi duyệt được loại chứng từ này.');
    case 'AMOUNT_GAP':
      return plain(
        type.hasAmount
          ? `Giá trị ${lowerFirst(rangeText(from, to))} chưa có luồng nào nhận, ${unmatched}.`
          : `Các luồng đang dùng đều đặt khoảng giá trị, mà loại này không có giá trị tiền: không luồng nào được chọn, ${unmatched}.`,
      );
    case 'FLOW_NEVER_USED':
      return plain(
        !type.hasAmount && flow !== undefined && (flow.minAmount !== null || flow.maxAmount !== null)
          ? `${name} không bao giờ được dùng, vì có đặt khoảng giá trị mà loại này không có giá trị tiền.`
          : `${name} không bao giờ được dùng, vì luồng khác luôn được chọn trước.`,
      );
    case 'ROLE_CANNOT_APPROVE':
      return { before: `${level}vai trò`, roleId, after: 'không có quyền duyệt loại này nên chứng từ dừng lại ở đó.' };
    case 'ROLE_WITHOUT_HOLDER':
      return { before: `${level}chưa có người nào đang giữ vai trò`, roleId, after: 'nên chứng từ dừng lại ở đó.' };
  }
}

const lowerFirst = (text: string): string => text.charAt(0).toLowerCase() + text.slice(1);

/** Luồng đang dùng đứng trước, rồi theo cận dưới, rồi theo tên. */
export function byRange(a: FlowSummary, b: FlowSummary): number {
  if (a.active !== b.active) {
    return a.active ? -1 : 1;
  }
  return compare(a.minAmount ?? '0', b.minAmount ?? '0') || a.name.localeCompare(b.name, 'vi');
}
