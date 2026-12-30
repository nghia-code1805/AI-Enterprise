import type { LotIssue, MoveDirection, MoveType, StockPartnerType } from '@api/generated';
import type { MepTagView } from '@ui';

export const MOVE_TYPES: Readonly<Record<MoveType, string>> = {
  PURCHASE: 'Nhập mua',
  SALES_RETURN: 'Nhập hàng bán trả lại',
  PRODUCTION_RECEIPT: 'Nhập sản phẩm',
  MATERIAL_RETURN: 'Nhập vật tư trả lại',
  PRODUCTION_SCRAP: 'Nhập phế liệu',
  OPENING: 'Tồn đầu kỳ',
  SALES: 'Xuất bán',
  PURCHASE_RETURN: 'Xuất trả nhà cung cấp',
  PRODUCTION_ISSUE: 'Xuất vật tư sản xuất',
  OVERHEAD: 'Xuất dùng chung',
  TRANSFER: 'Chuyển kho',
};

export const MOVE_TYPE_TAGS: Readonly<Record<string, MepTagView>> = Object.fromEntries(
  Object.entries(MOVE_TYPES).map(([type, label]) => [type, { label, tone: 'neutral' as const }]),
);

export const isMoveType = (value: string | undefined): value is MoveType =>
  value !== undefined && Object.hasOwn(MOVE_TYPES, value);

/** Các loại lập và sửa được ở màn hình này. Phiếu của xưởng có màn hình riêng; tồn đầu kỳ nhập bằng tệp. */
const EDITABLE: ReadonlySet<MoveType> = new Set([
  'PURCHASE',
  'SALES_RETURN',
  'SALES',
  'PURCHASE_RETURN',
  'OVERHEAD',
  'TRANSFER',
]);
export const isEditableType = (type: MoveType): boolean => EDITABLE.has(type);

/** Loại có bước kiểm hàng: ghi số đạt, số không đạt. */
export const isInspected = (type: MoveType): boolean => type === 'PURCHASE' || type === 'PRODUCTION_RECEIPT';

/** Các loại lập tay, không cần chứng từ nguồn. */
export type ManualMoveType = Extract<MoveType, 'TRANSFER' | 'OVERHEAD'>;

/** Xuất qua tài khoản này thì chi phí được phân bổ nhiều tháng. */
export const isDeferred = (account: string | null | undefined): boolean => account?.startsWith('242') === true;

interface Kind {
  documentType: string;
  /** Viết thường, dùng giữa câu. */
  noun: string;
  title: string;
  warehouse: string;
}

export const KINDS: Readonly<Record<MoveDirection, Kind>> = {
  RECEIPT: { documentType: 'STOCK_RECEIPT', noun: 'phiếu nhập kho', title: 'Phiếu nhập kho', warehouse: 'Kho nhập' },
  ISSUE: { documentType: 'STOCK_ISSUE', noun: 'phiếu xuất kho', title: 'Phiếu xuất kho', warehouse: 'Kho xuất' },
  TRANSFER: {
    documentType: 'STOCK_TRANSFER',
    noun: 'phiếu chuyển kho',
    title: 'Phiếu chuyển kho',
    warehouse: 'Kho đi',
  },
};

export const PARTNERS: Readonly<Record<StockPartnerType, string>> = {
  CUSTOMER: 'Khách hàng',
  SUPPLIER: 'Nhà cung cấp',
};

export function lotIssueText(issue: LotIssue, skippedLotNo: string | null): string {
  return issue === 'EXPIRED'
    ? 'lô đã hết hạn dùng'
    : `còn lô phải lấy trước${skippedLotNo === null ? '' : `: ${skippedLotNo}`}`;
}

/** Quyền xem chứng từ nguồn: thiếu thì chỉ hiện số, không thành liên kết. */
const READ_SOURCE: Readonly<Record<string, string>> = {
  SALES_ORDER: 'sales.order:read',
  SALES_RETURN: 'sales.return:read',
  PURCHASE_ORDER: 'purchasing.order:read',
};
export const sourcePermission = (type: string): string | null => READ_SOURCE[type] ?? null;
