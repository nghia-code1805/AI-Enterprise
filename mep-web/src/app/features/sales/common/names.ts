import type { InvoiceKind, PriceListStatus, SalesReturnKind } from '@api/generated';
import { VAT_CATEGORY } from '@shared/document';
import type { MepOption, MepTagView } from '@ui';

/** Tình trạng giao hàng của đơn bán; `CLOSED` là đơn đã đóng, không giao thêm. */
export const DELIVERING: Readonly<Record<'NONE' | 'PARTIAL' | 'FULL' | 'CLOSED', MepTagView>> = {
  NONE: { label: 'Chưa giao', tone: 'neutral' },
  PARTIAL: { label: 'Giao một phần', tone: 'waiting' },
  FULL: { label: 'Đã giao đủ', tone: 'good' },
  CLOSED: { label: 'Đã đóng', tone: 'neutral' },
};

export const PRICE_LIST_STATUS: Readonly<Record<PriceListStatus, MepTagView>> = {
  ACTIVE: { label: 'Đang dùng', tone: 'good' },
  INACTIVE: { label: 'Ngừng dùng', tone: 'neutral' },
};

export const INVOICE_KIND: Readonly<Record<InvoiceKind, string>> = {
  GOODS: 'Bán hàng',
  OTHER_INCOME: 'Thu nhập khác',
};

export const RETURN_KIND: Readonly<Record<SalesReturnKind, string>> = {
  RETURN: 'Trả lại hàng',
  ALLOWANCE: 'Giảm giá',
};

/** Lựa chọn của ô chọn từ một bảng tên. */
export const optionsOf = (names: Readonly<Record<string, string>>): readonly MepOption[] =>
  Object.entries(names).map(([value, label]) => ({ value, label }));

export const VAT_OPTIONS = optionsOf(VAT_CATEGORY);
