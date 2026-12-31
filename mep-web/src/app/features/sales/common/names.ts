import { optionsOf } from '@shared/records';
import type { InvoiceKind, PriceListStatus, SalesReturnKind } from '@api/generated';
import { VAT_CATEGORY } from '@shared/document';
import type { MepTagView } from '@ui';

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

export const VAT_OPTIONS = optionsOf(VAT_CATEGORY);
