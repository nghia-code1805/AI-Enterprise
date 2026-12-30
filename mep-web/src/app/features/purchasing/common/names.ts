import type { RfqStatus, SupplierCreditNoteKind, SupplierInvoiceKind } from '@api/generated';
import { VAT_CATEGORY } from '@shared/document';
import type { MepOption, MepTagView } from '@ui';

export const RFQ_STATUS: Readonly<Record<RfqStatus, MepTagView>> = {
  OPEN: { label: 'Đang hỏi giá', tone: 'waiting' },
  CLOSED: { label: 'Đã chọn', tone: 'good' },
  CANCELLED: { label: 'Đã hủy', tone: 'neutral' },
};

/** Tình trạng nhận hàng của đơn mua; `CLOSED` là đơn đã đóng, không nhận thêm. */
export const RECEIVING: Readonly<Record<'NONE' | 'PARTIAL' | 'FULL' | 'CLOSED', MepTagView>> = {
  NONE: { label: 'Chưa nhận', tone: 'neutral' },
  PARTIAL: { label: 'Nhận một phần', tone: 'waiting' },
  FULL: { label: 'Đã nhận đủ', tone: 'good' },
  CLOSED: { label: 'Đã đóng', tone: 'neutral' },
};

export const INVOICE_KIND: Readonly<Record<SupplierInvoiceKind, string>> = {
  GOODS: 'Hàng hóa',
  SERVICE: 'Dịch vụ',
  ASSET: 'Tài sản cố định',
};

export const CREDIT_KIND: Readonly<Record<SupplierCreditNoteKind, string>> = {
  RETURN: 'Trả hàng',
  ALLOWANCE: 'Giảm giá',
};

/** Lựa chọn của ô chọn từ một bảng tên. */
export const optionsOf = (names: Readonly<Record<string, string>>): readonly MepOption[] =>
  Object.entries(names).map(([value, label]) => ({ value, label }));

export const VAT_OPTIONS = optionsOf(VAT_CATEGORY);

/** Ký hiệu và số của hóa đơn giấy: `1C26TAA 125`. */
export const paperNumber = ({
  invoiceSeries,
  invoiceNo,
}: {
  invoiceSeries: string | null;
  invoiceNo: string;
}): string => (invoiceSeries === null ? invoiceNo : `${invoiceSeries} ${invoiceNo}`);
