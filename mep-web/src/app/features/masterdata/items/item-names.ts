import type { AccountingGroup, ItemTracking, ItemType, VatCategory } from '@api/generated';

export const ITEM_TYPE: Readonly<Record<ItemType, string>> = {
  RAW_MATERIAL: 'Nguyên vật liệu',
  SEMI_FINISHED: 'Bán thành phẩm',
  FINISHED_GOOD: 'Thành phẩm',
  MERCHANDISE: 'Hàng hóa',
  TOOL: 'Công cụ, dụng cụ',
  SERVICE: 'Dịch vụ',
};

export const ACCOUNTING_GROUP: Readonly<Record<AccountingGroup, string>> = {
  RAW_MATERIAL: 'Nguyên vật liệu',
  SEMI_FINISHED: 'Bán thành phẩm',
  FINISHED_GOODS: 'Thành phẩm',
  MERCHANDISE: 'Hàng hóa',
  TOOLS: 'Công cụ, dụng cụ',
  SERVICE: 'Dịch vụ',
};

/** Nhóm hạch toán đi theo loại, như `ItemType.defaultAccountingGroup()` của lõi. */
export const DEFAULT_GROUP: Readonly<Record<ItemType, AccountingGroup>> = {
  RAW_MATERIAL: 'RAW_MATERIAL',
  SEMI_FINISHED: 'SEMI_FINISHED',
  FINISHED_GOOD: 'FINISHED_GOODS',
  MERCHANDISE: 'MERCHANDISE',
  TOOL: 'TOOLS',
  SERVICE: 'SERVICE',
};

export const TRACKING: Readonly<Record<ItemTracking, string>> = {
  NONE: 'Không theo dõi riêng',
  LOT: 'Theo lô',
  SERIAL: 'Theo số seri',
};

export const VAT_CATEGORY: Readonly<Record<VatCategory, string>> = {
  STANDARD: 'Thuế suất phổ thông',
  REDUCED: 'Thuế suất giảm',
  ZERO: 'Thuế suất 0%',
  EXEMPT: 'Không chịu thuế',
  NOT_DECLARED: 'Không kê khai, không tính thuế',
};
