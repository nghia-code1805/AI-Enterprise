import type {
  AutoMatchReason,
  BankMatchDocType,
  BankMatchStatus,
  BankStatementRequestStatus,
  CashKind,
  PaymentKind,
  ReceiptKind,
  TaxType,
  TransferKind,
  TransferLineStatus,
  TransferStatus,
} from '@api/generated';
import { isKeyOf } from '@shared/records';
import type { MepTagView } from '@ui';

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

/** Tình trạng của một giao dịch trên sao kê. */
export const MATCH_STATUS: Readonly<Record<BankMatchStatus, string>> = {
  UNMATCHED: 'Chưa xử lý',
  MATCHED: 'Đã khớp',
  IGNORED: 'Đã bỏ qua',
};
export const isMatchStatus = isKeyOf(MATCH_STATUS);

/** Chứng từ mà một giao dịch khớp tới, và phân hệ con có trang của nó. */
export const MATCH_DOC: Readonly<Record<BankMatchDocType, { label: string; path: string; permission: string }>> = {
  RECEIPT: { label: 'Phiếu thu', path: '/finance/receipts', permission: 'finance.receipt:read' },
  PAYMENT: { label: 'Phiếu chi', path: '/finance/payments', permission: 'finance.payment:read' },
  TRANSFER_ORDER: {
    label: 'Lệnh chuyển tiền',
    path: '/finance/transfer-orders',
    permission: 'finance.transfer-order:read',
  },
  RECEIPT_REVERSAL: { label: 'Phiếu đảo phiếu thu', path: '/finance/receipts', permission: 'finance.receipt:read' },
  PAYMENT_REVERSAL: { label: 'Phiếu đảo phiếu chi', path: '/finance/payments', permission: 'finance.payment:read' },
};

/** Vì sao một giao dịch không tự khớp được. */
export const AUTO_MATCH_REASON: Readonly<Record<AutoMatchReason, string>> = {
  NO_REFERENCE: 'Nội dung không có số phiếu hay số tham chiếu nào đã ghi trên phiếu thu.',
  DOCUMENT_NOT_FOUND: 'Nội dung có số phiếu, nhưng không có phiếu nào mang số đó.',
  AMBIGUOUS: 'Có nhiều phiếu, hoặc nhiều giao dịch, cùng ứng với nội dung này.',
  OTHER_CASH_ACCOUNT: 'Phiếu nêu trong nội dung thuộc quỹ khác.',
  NOT_APPROVED: 'Phiếu nêu trong nội dung chưa duyệt, hoặc lệnh chuyển tiền chưa xuất tệp.',
  ALREADY_MATCHED: 'Phiếu nêu trong nội dung đã khớp với giao dịch khác.',
  AMOUNT_DIFFERS: 'Số tiền khác với phiếu nêu trong nội dung.',
  NO_PERMISSION: 'Bạn không có quyền xem loại phiếu của giao dịch này.',
};

export const FETCH_STATUS: Readonly<Record<BankStatementRequestStatus, MepTagView>> = {
  PENDING: { label: 'Đang chờ ngân hàng', tone: 'waiting' },
  DONE: { label: 'Xong', tone: 'good' },
  FAILED: { label: 'Không lấy được', tone: 'bad' },
};

export const TRANSFER_KIND: Readonly<Record<TransferKind, string>> = {
  SUPPLIER: 'Nhà cung cấp, khách hàng',
  PAYROLL: 'Lương, tạm ứng',
};

export const TRANSFER_STATUS: Readonly<Record<TransferStatus, MepTagView>> = {
  OPEN: { label: 'Chưa xuất tệp', tone: 'waiting' },
  EXPORTED: { label: 'Đã xuất tệp', tone: 'info' },
  CANCELLED: { label: 'Đã hủy', tone: 'neutral' },
};
export const isTransferStatus = isKeyOf(TRANSFER_STATUS);

export const TRANSFER_LINE_STATUS: Readonly<Record<TransferLineStatus, string>> = {
  ACTIVE: '',
  FAILED: 'Ngân hàng chưa trả',
  CANCELLED: 'Đã nhả khỏi lệnh',
};
