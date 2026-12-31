import type { CashKind, PaymentKind, ReceiptKind, TaxType } from '@api/generated';
import { isKeyOf } from '@shared/records';

export const RECEIPT_KIND: Readonly<Record<ReceiptKind, string>> = {
  CUSTOMER: 'Khách hàng trả tiền',
  SUPPLIER_REFUND: 'Nhà cung cấp hoàn tiền',
  SALARY_RETURN: 'Ngân hàng trả lại lương',
};

export const PAYMENT_KIND: Readonly<Record<PaymentKind, string>> = {
  SUPPLIER: 'Trả nhà cung cấp',
  CUSTOMER_REFUND: 'Trả lại khách hàng',
  SALARY: 'Chi lương',
  SALARY_ADVANCE: 'Chi tạm ứng lương',
  INSURANCE: 'Nộp bảo hiểm',
  INCOME_TAX: 'Nộp thuế thu nhập cá nhân',
  TAX: 'Nộp thuế khác',
};

export const CASH_KIND: Readonly<Record<CashKind, string>> = {
  CASH: 'Tiền mặt',
  BANK: 'Tài khoản ngân hàng',
};

/** Loại thuế và tài khoản mặc định của nó; tài khoản chi tiết phải bắt đầu bằng số hiệu này (`TaxType` của lõi). */
export const TAX_TYPE: Readonly<Record<TaxType, { label: string; account: string }>> = {
  VAT: { label: 'Giá trị gia tăng', account: '33311' },
  VAT_IMPORT: { label: 'Giá trị gia tăng hàng nhập khẩu', account: '33312' },
  CORPORATE_INCOME: { label: 'Thu nhập doanh nghiệp', account: '3334' },
  EXCISE: { label: 'Tiêu thụ đặc biệt', account: '3332' },
  CUSTOMS: { label: 'Xuất khẩu, nhập khẩu', account: '3333' },
  NATURAL_RESOURCE: { label: 'Tài nguyên', account: '3336' },
  LAND: { label: 'Nhà đất, tiền thuê đất', account: '3337' },
  ENVIRONMENT: { label: 'Bảo vệ môi trường', account: '33381' },
  OTHER: { label: 'Thuế khác', account: '33382' },
  FEE: { label: 'Phí, lệ phí, tiền phạt', account: '3339' },
};

export const isReceiptKind = isKeyOf(RECEIPT_KIND);
export const isPaymentKind = isKeyOf(PAYMENT_KIND);

/** Loại kèm dấu phiếu đảo, cho danh sách và trang chi tiết. */
export const kindText = (label: string, reversalOfId: string | null): string =>
  reversalOfId === null ? label : `${label} (phiếu đảo)`;
