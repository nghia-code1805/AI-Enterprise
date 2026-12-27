import { ApiError, ErrorCodes } from './api-error';

/**
 * Cách giao diện xử lý một lỗi (cột "Giao diện nên" của `docs/api/ma-loi.md`):
 * - `field-errors`: tô đỏ ô theo `errors[]` (`applyFieldErrors`), hiện tóm tắt.
 * - `conflict-reload`: hộp thoại "đã bị người khác sửa", tải lại bản ghi, không tự ghi đè.
 * - `relogin`: chuyển sang đăng nhập (interceptor đã làm), sau đó quay về trang cũ.
 * - `forbidden`: báo không có quyền, không đăng nhập lại.
 * - `not-found`: báo không tìm thấy.
 * - `retry-same-key`: chờ rồi gửi lại **cùng** `Idempotency-Key`.
 * - `programming-error`: lỗi lập trình giao diện, câu chung kèm `traceId`; không hiện `detail` kỹ thuật.
 * - `show-detail`: hiện `detail` của máy chủ (kèm `traceId`).
 * - `busy-retry`: báo bận, cho bấm thử lại (ghi thì cùng khóa).
 * - `document-state-reload`: tải lại chứng từ rồi hiện trạng thái hiện tại.
 * - `self-approval`: người lập không được tự duyệt.
 * - `numbering-unavailable`: chưa cấp được số chứng từ.
 * - `step-up`: cần đăng nhập hai lớp (RFC 9470): không tự chuyển trang (mất dữ liệu đang nhập), hiện nút "Xác thực" đăng nhập lại
 *   với `acr_values` và `max_age` của máy chủ.
 */
export type ErrorPolicyKind =
  | 'field-errors'
  | 'conflict-reload'
  | 'relogin'
  | 'forbidden'
  | 'not-found'
  | 'retry-same-key'
  | 'programming-error'
  | 'show-detail'
  | 'busy-retry'
  | 'document-state-reload'
  | 'self-approval'
  | 'numbering-unavailable'
  | 'step-up';

/**
 * Mã → cách xử lý. **Mỗi khóa là một dòng bắt đầu bằng `'MEP-…':`** để `npm run check:error-codes` so hai chiều với
 * `docs/api/ma-loi.md` (thêm mã ở tài liệu thì thêm dòng ở đây, và ngược lại). Mã `MEP-WEB-*` chỉ của giao diện.
 */
export const ERROR_POLICY: Readonly<Record<string, ErrorPolicyKind>> = {
  'MEP-API-VALIDATION': 'field-errors',
  'MEP-API-MALFORMED-BODY': 'programming-error',
  'MEP-API-INVALID-PARAMETER': 'programming-error',
  'MEP-API-IDEMPOTENCY-KEY-INVALID': 'programming-error',
  'MEP-API-REQUEST-REJECTED': 'show-detail',
  'MEP-API-UNAUTHENTICATED': 'relogin',
  'MEP-API-FORBIDDEN': 'forbidden',
  'MEP-API-NOT-FOUND': 'not-found',
  'MEP-API-METHOD-NOT-ALLOWED': 'programming-error',
  'MEP-API-NOT-ACCEPTABLE': 'programming-error',
  'MEP-API-CONFLICT': 'conflict-reload',
  'MEP-API-DATA-INTEGRITY': 'show-detail',
  'MEP-API-IDEMPOTENCY-IN-PROGRESS': 'retry-same-key',
  'MEP-API-PAYLOAD-TOO-LARGE': 'show-detail',
  'MEP-API-UNSUPPORTED-MEDIA-TYPE': 'programming-error',
  'MEP-API-IDEMPOTENCY-KEY-REUSED': 'programming-error',
  'MEP-API-PRECONDITION-REQUIRED': 'programming-error',
  'MEP-API-INTERNAL': 'show-detail',
  'MEP-API-BUSY': 'busy-retry',
  'MEP-PLT-DOCUMENT-INVALID-STATE': 'document-state-reload',
  'MEP-PLT-SELF-APPROVAL': 'self-approval',
  'MEP-PLT-NUMBERING-UNAVAILABLE': 'numbering-unavailable',
  'MEP-PLT-MFA-REQUIRED': 'step-up',
  'MEP-PLT-SEPARATION-VIOLATION': 'show-detail',
  'MEP-PLT-APPROVER-NOT-ELIGIBLE': 'show-detail',
  'MEP-PLT-APPROVAL-FLOW-MISSING': 'show-detail',
  'MEP-PLT-APPROVAL-FLOW-NAME-TAKEN': 'show-detail',
  'MEP-PLT-APPROVAL-FLOW-ROLE-UNKNOWN': 'show-detail',
  'MEP-PLT-DUTY-CONFLICT': 'show-detail',
  'MEP-PLT-DUTY-EXCEPTION-FORBIDDEN': 'show-detail',
  'MEP-PLT-UNKNOWN-PERMISSION': 'show-detail',
  'MEP-PLT-ROLE-IN-USE': 'show-detail',
  'MEP-PLT-ROLE-NAME-TAKEN': 'show-detail',
  'MEP-PLT-ROLE-ALREADY-ASSIGNED': 'show-detail',
  'MEP-PLT-USER-ALREADY-REGISTERED': 'show-detail',
  'MEP-PLT-SELF-DISABLE': 'show-detail',
  'MEP-PLT-ORG-UNIT-NOT-FOUND': 'show-detail',
  'MEP-PLT-TENANT-INACTIVE': 'show-detail',
  'MEP-PLT-TENANT-CODE-TAKEN': 'show-detail',
  'MEP-PLT-LEGAL-PARAM-NOT-FOUND': 'show-detail',
  'MEP-PLT-LEGAL-PARAM-UNIT-MISMATCH': 'show-detail',
  'MEP-PLT-ACCOUNT-REQUEST-DUPLICATE': 'show-detail',
  'MEP-PLT-ACCOUNT-REQUEST-LIMIT': 'show-detail',
  'MEP-PLT-ACCOUNT-REQUEST-INVALID-STATE': 'show-detail',
  'MEP-PLT-ACCOUNT-REQUEST-ACCOUNT-TAKEN': 'show-detail',
  'MEP-PLT-IMPORT-UNKNOWN-KIND': 'show-detail',
  'MEP-PLT-IMPORT-FILE-INVALID': 'show-detail',
  'MEP-PLT-IMPORT-DUPLICATE-FILE': 'show-detail',
  'MEP-PLT-IMPORT-HAS-ERRORS': 'show-detail',
  'MEP-PLT-IMPORT-NOT-STAGED': 'show-detail',
  'MEP-PLT-IMPORT-TOO-MANY-OPEN': 'show-detail',
  'MEP-MD-CODE-TAKEN': 'show-detail',
  'MEP-MD-PARENT-INVALID': 'show-detail',
  'MEP-MD-HIERARCHY-CYCLE': 'show-detail',
  'MEP-MD-HAS-ACTIVE-CHILDREN': 'show-detail',
  'MEP-MD-IN-USE': 'show-detail',
  'MEP-MD-REFERENCE-INACTIVE': 'show-detail',
  'MEP-MD-TAX-CODE-TAKEN': 'show-detail',
  'MEP-MD-INVALID-STATE': 'show-detail',
  'MEP-MD-SELF-APPROVAL': 'show-detail',
  'MEP-MD-FIELD-LOCKED': 'show-detail',
  'MEP-MD-ITEM-INVALID': 'show-detail',
  'MEP-MD-CONVERSION-INVALID': 'show-detail',
  'MEP-MD-LINK-EXISTS': 'show-detail',
  'MEP-MD-LINK-TAX-CODE-MISMATCH': 'show-detail',
  'MEP-MD-EXCHANGE-RATE-NOT-FOUND': 'show-detail',
  'MEP-MD-EXCHANGE-RATE-INVALID': 'field-errors',
  'MEP-MD-CREDIT-LIMIT-CHANGE-PENDING': 'show-detail',
  'MEP-MD-CREDIT-LIMIT-CHANGE-STALE': 'show-detail',
  'MEP-MD-IDENTITY-CHANGE-PENDING': 'show-detail',
  'MEP-MD-IDENTITY-CHANGE-STALE': 'show-detail',
  'MEP-MD-BARCODE-TAKEN': 'show-detail',
  'MEP-ACC-CODE-TAKEN': 'show-detail',
  'MEP-ACC-SYSTEM-ACCOUNT-INVALID': 'show-detail',
  'MEP-ACC-PARENT-INVALID': 'show-detail',
  'MEP-ACC-HAS-ACTIVE-CHILDREN': 'show-detail',
  'MEP-ACC-ACCOUNT-HAS-ENTRIES': 'show-detail',
  'MEP-ACC-ACCOUNT-HAS-BALANCE': 'show-detail',
  'MEP-ACC-REPORT-TAG-INVALID': 'show-detail',
  'MEP-ACC-LEDGER-BOOK-TOO-LARGE': 'show-detail',
  'MEP-ACC-ACCOUNT-NOT-POSTABLE': 'show-detail',
  'MEP-ACC-UNBALANCED': 'show-detail',
  'MEP-ACC-PERIOD-NOT-OPEN': 'show-detail',
  'MEP-ACC-FISCAL-YEAR-INVALID': 'show-detail',
  'MEP-ACC-PERIOD-ORDER': 'show-detail',
  'MEP-ACC-PERIOD-HAS-PENDING': 'show-detail',
  'MEP-ACC-NOT-REVERSIBLE': 'show-detail',
  'MEP-ACC-ALREADY-REVERSED': 'show-detail',
  'MEP-ACC-POSTING-RULE-INVALID': 'field-errors',
  'MEP-ACC-POSTING-RULE-EXISTS': 'show-detail',
  'MEP-ACC-POSTING-RULE-NOT-FOUND': 'show-detail',
  'MEP-ACC-POSTING-FIELD-INVALID': 'show-detail',
  'MEP-ACC-POSTING-EVENT-INVALID-STATE': 'conflict-reload',
  'MEP-ACC-REVERSAL-BLOCKED': 'show-detail',
  'MEP-ACC-PARTNER-REQUIRED': 'show-detail',
  'MEP-ACC-CLEARING-INVALID': 'show-detail',
  'MEP-ACC-CLEARING-INVALID-STATE': 'conflict-reload',
  'MEP-ACC-FX-NOT-SUPPORTED': 'show-detail',
  'MEP-ACC-PRODUCTION-ORDER-INVALID': 'show-detail',
  'MEP-ACC-NETTING-INVALID': 'show-detail',
  'MEP-ACC-ASSET-INVALID': 'show-detail',
  'MEP-ACC-ASSET-CODE-TAKEN': 'show-detail',
  'MEP-ACC-DEPRECIATION-INVALID': 'show-detail',
  'MEP-ACC-DEPRECIATION-STALE': 'conflict-reload',
  'MEP-ACC-ASSET-DISPOSAL-INVALID': 'show-detail',
  'MEP-ACC-ASSET-DISPOSAL-STALE': 'conflict-reload',
  'MEP-ACC-DISPOSAL-INVOICE-INVALID': 'show-detail',
  'MEP-ACC-DEFERRED-EXPENSE-INVALID': 'show-detail',
  'MEP-ACC-DEFERRED-EXPENSE-CODE-TAKEN': 'show-detail',
  'MEP-ACC-ALLOCATION-INVALID': 'show-detail',
  'MEP-ACC-ALLOCATION-STALE': 'conflict-reload',
  'MEP-ACC-VAT-DEDUCTION-INVALID': 'show-detail',
  'MEP-ACC-VAT-DEDUCTION-STALE': 'conflict-reload',
  'MEP-ACC-FX-REVALUATION-INVALID': 'show-detail',
  'MEP-ACC-FX-REVALUATION-STALE': 'conflict-reload',
  'MEP-ACC-CLOSING-INVALID': 'show-detail',
  'MEP-ACC-CLOSING-STALE': 'conflict-reload',
  'MEP-ACC-PROFIT-TRANSFER-INVALID': 'show-detail',
  'MEP-ACC-PROFIT-TRANSFER-STALE': 'conflict-reload',
  'MEP-ACC-COSTING-INVALID': 'show-detail',
  'MEP-ACC-COSTING-STALE': 'conflict-reload',
  'MEP-ACC-COSTING-CLOSED': 'show-detail',
  'MEP-ACC-OPENING-BALANCE-INVALID': 'show-detail',
  'MEP-ACC-OPENING-BALANCE-MISMATCH': 'show-detail',
  'MEP-ACC-ENTRY-BEFORE-OPENING': 'show-detail',
  'MEP-FIN-CODE-TAKEN': 'show-detail',
  'MEP-FIN-IN-USE': 'show-detail',
  'MEP-FIN-REFERENCE-INVALID': 'show-detail',
  'MEP-FIN-RECEIPT-INVALID': 'show-detail',
  'MEP-FIN-PAYMENT-INVALID': 'show-detail',
  'MEP-FIN-PAYEE-CHANGED': 'show-detail',
  'MEP-FIN-REFUND-EXCEEDS-CREDIT': 'show-detail',
  'MEP-FIN-PAYROLL-DATE': 'show-detail',
  'MEP-FIN-NOT-REVERSIBLE': 'show-detail',
  'MEP-FIN-ALREADY-REVERSED': 'show-detail',
  'MEP-FIN-STATEMENT-INVALID': 'show-detail',
  'MEP-FIN-STATEMENT-DUPLICATE': 'show-detail',
  'MEP-FIN-MATCH-INVALID': 'show-detail',
  'MEP-FIN-TRANSFER-ORDER-INVALID': 'show-detail',
  'MEP-FIN-TRANSFER-ORDER-INVALID-STATE': 'show-detail',
  'MEP-FIN-TRANSFER-ORDER-STALE': 'show-detail',
  'MEP-FIN-TRANSFER-ORDER-SEPARATION': 'show-detail',
  'MEP-INV-STOCK-MOVE-INVALID': 'show-detail',
  'MEP-INV-LOT-INVALID': 'show-detail',
  'MEP-INV-INSUFFICIENT-STOCK': 'show-detail',
  'MEP-INV-REVERSAL-NOT-POSSIBLE': 'show-detail',
  'MEP-INV-NOT-REVERSIBLE': 'show-detail',
  'MEP-INV-ALREADY-REVERSED': 'show-detail',
  'MEP-INV-SOURCE-UNAVAILABLE': 'show-detail',
  'MEP-INV-COSTING-POLICY-LOCKED': 'show-detail',
  'MEP-INV-STOCK-COUNT-INVALID': 'show-detail',
  'MEP-INV-STOCK-COUNT-STALE': 'show-detail',
  'MEP-INV-BIN-TRANSFER-INVALID': 'show-detail',
  'MEP-INV-BIN-TRANSFER-CONFLICT': 'show-detail',
  'MEP-INV-ITEM-SETTING-INVALID': 'show-detail',
  'MEP-PUR-REQUISITION-INVALID': 'show-detail',
  'MEP-PUR-REQUISITION-USED': 'show-detail',
  'MEP-PUR-ORDER-INVALID': 'show-detail',
  'MEP-PUR-REFERENCE-INVALID': 'show-detail',
  'MEP-PUR-ORDER-NOT-OPEN': 'show-detail',
  'MEP-PUR-RECEIPT-EXCEEDS-ORDER': 'show-detail',
  'MEP-PUR-SELF-RECEIPT': 'show-detail',
  'MEP-PUR-RECEIPT-INVOICED': 'show-detail',
  'MEP-PUR-INVOICE-INVALID': 'show-detail',
  'MEP-PUR-INVOICE-QUANTITY-EXCEEDED': 'show-detail',
  'MEP-PUR-INVOICE-STALE': 'show-detail',
  'MEP-PUR-RECEIPT-IN-USE': 'show-detail',
  'MEP-PUR-RETURN-EXCEEDS-RECEIPT': 'show-detail',
  'MEP-PUR-CREDIT-NOTE-INVALID': 'show-detail',
  'MEP-PUR-CREDIT-EXCEEDS-INVOICE': 'show-detail',
  'MEP-PUR-CREDIT-NOTE-STALE': 'show-detail',
  'MEP-PUR-NOT-REVERSIBLE': 'show-detail',
  'MEP-PUR-ALREADY-REVERSED': 'show-detail',
  'MEP-PUR-RFQ-INVALID': 'show-detail',
  'MEP-PUR-RFQ-CODE-TAKEN': 'show-detail',
  'MEP-PUR-RFQ-NOT-OPEN': 'show-detail',
  'MEP-SAL-PRICE-LIST-INVALID': 'show-detail',
  'MEP-SAL-PRICE-LIST-CODE-TAKEN': 'show-detail',
  'MEP-SAL-QUOTATION-INVALID': 'show-detail',
  'MEP-SAL-QUOTATION-USED': 'show-detail',
  'MEP-SAL-ORDER-INVALID': 'show-detail',
  'MEP-SAL-REFERENCE-INVALID': 'show-detail',
  'MEP-SAL-CREDIT-LIMIT-EXCEEDED': 'show-detail',
  'MEP-SAL-ORDER-NOT-OPEN': 'show-detail',
  'MEP-SAL-DELIVERY-EXCEEDS-ORDER': 'show-detail',
  'MEP-SAL-DELIVERY-INVOICED': 'show-detail',
  'MEP-SAL-INVOICE-INVALID': 'show-detail',
  'MEP-SAL-INVOICE-QUANTITY-EXCEEDED': 'show-detail',
  'MEP-SAL-EINVOICE-INVALID-STATE': 'show-detail',
  'MEP-SAL-NOT-CANCELLABLE': 'show-detail',
  'MEP-SAL-NOT-REPLACEABLE': 'show-detail',
  'MEP-SAL-RETURN-INVALID': 'show-detail',
  'MEP-SAL-RETURN-EXCEEDS-INVOICE': 'show-detail',
  'MEP-SAL-RETURN-STALE': 'show-detail',
  'MEP-SAL-RETURN-NOT-OPEN': 'show-detail',
  'MEP-SAL-RETURN-RECEIPT-EXCEEDS': 'show-detail',
  'MEP-MFG-WORK-CENTER-INVALID': 'show-detail',
  'MEP-MFG-WORK-CENTER-CODE-TAKEN': 'show-detail',
  'MEP-MFG-WORK-CENTER-IN-USE': 'show-detail',
  'MEP-MFG-BOM-INVALID': 'show-detail',
  'MEP-MFG-BOM-CYCLE': 'show-detail',
  'MEP-MFG-ROUTING-INVALID': 'show-detail',
  'MEP-MFG-VERSION-INVALID-STATE': 'show-detail',
  'MEP-MFG-EFFECTIVE-DATE-TAKEN': 'show-detail',
  'MEP-MFG-ITEM-PLANNING-INVALID': 'show-detail',
  'MEP-MFG-PLANNED-COST-INVALID': 'show-detail',
  'MEP-MFG-ORDER-INVALID': 'show-detail',
  'MEP-MFG-BOM-NOT-FOUND': 'show-detail',
  'MEP-MFG-ORDER-NOT-OPEN': 'show-detail',
  'MEP-MFG-ORDER-HAS-OPEN-MOVES': 'show-detail',
  'MEP-MFG-STOCK-MOVE-INVALID': 'show-detail',
  'MEP-MFG-ISSUE-EXCEEDS-NORM': 'show-detail',
  'MEP-MFG-RETURN-EXCEEDS-ISSUE': 'show-detail',
  'MEP-MFG-RECEIPT-EXCEEDS-OUTPUT': 'show-detail',
  'MEP-MFG-PLANNED-COST-MISSING': 'show-detail',
  'MEP-MFG-MOVE-NOT-REVERSIBLE': 'show-detail',
  'MEP-MFG-ORDER-HAS-OPEN-REPORTS': 'show-detail',
  'MEP-MFG-REPORT-INVALID': 'show-detail',
  'MEP-MFG-REPORT-DUPLICATE': 'show-detail',
  'MEP-MFG-REPORT-EXCEEDS': 'show-detail',
  'MEP-MFG-REPORT-NOT-REVERSIBLE': 'show-detail',
  'MEP-MFG-CAPACITY-INVALID': 'show-detail',
  'MEP-MFG-PLAN-INVALID': 'show-detail',
  'MEP-MFG-MRP-RUNNING': 'show-detail',
  'MEP-MFG-SCHEDULE-INVALID': 'show-detail',
  'MEP-MFG-SCHEDULE-RUNNING': 'show-detail',
  'MEP-MFG-STATION-CODE-TAKEN': 'show-detail',
  'MEP-MFG-STATION-INVALID': 'show-detail',
  'MEP-MFG-STATION-NOT-ASSIGNED': 'show-detail',
  'MEP-MFG-STATION-SIGN-IN-FAILED': 'show-detail',
  'MEP-MFG-STATION-SESSION-ENDED': 'show-detail',
  'MEP-MFG-STATION-PIN-CHANGE-REQUIRED': 'show-detail',
  'MEP-MFG-STATION-ENTRY-INVALID': 'show-detail',
  'MEP-MFG-STATION-WORK-OPEN': 'show-detail',
  'MEP-MFG-STATION-ENTRY-STATE': 'show-detail',
  'MEP-MFG-SUGGESTION-NOT-OPEN': 'show-detail',
  'MEP-HR-EMPLOYEE-INVALID': 'show-detail',
  'MEP-HR-EMPLOYEE-CODE-TAKEN': 'show-detail',
  'MEP-HR-PRIVATE-DATA-EXISTS': 'show-detail',
  'MEP-HR-BANK-ACCOUNT-EXISTS': 'show-detail',
  'MEP-HR-DEPENDENT-INVALID': 'show-detail',
  'MEP-HR-CONTRACT-INVALID': 'show-detail',
  'MEP-HR-SETTING-INVALID': 'show-detail',
  'MEP-HR-SHIFT-CODE-TAKEN': 'show-detail',
  'MEP-HR-LEAVE-INVALID': 'show-detail',
  'MEP-HR-LEAVE-BALANCE-EXCEEDED': 'show-detail',
  'MEP-HR-TIMESHEET-INVALID': 'show-detail',
  'MEP-HR-TIMESHEET-DUPLICATE': 'show-detail',
  'MEP-HR-TIMESHEET-NOT-REVERSIBLE': 'show-detail',
  'MEP-HR-TIME-CLOCK-INVALID': 'show-detail',
  'MEP-HR-TIME-CLOCK-CODE-TAKEN': 'show-detail',
  'MEP-HR-PIN-INVALID': 'show-detail',
  'MEP-HR-TIME-CLOCK-KEY-INVALID': 'show-detail',
  'MEP-HR-TIME-PUNCH-CLOSED': 'show-detail',
  'MEP-HR-PAY-COMPONENT-INVALID': 'show-detail',
  'MEP-HR-PAY-COMPONENT-CODE-TAKEN': 'show-detail',
  'MEP-HR-PAY-COMPONENT-INVALID-STATE': 'show-detail',
  'MEP-HR-PAYROLL-INVALID': 'show-detail',
  'MEP-HR-PAYROLL-DUPLICATE': 'show-detail',
  'MEP-HR-PAYROLL-CALCULATING': 'show-detail',
  'MEP-HR-PAYROLL-STALE': 'show-detail',
  'MEP-HR-PAYROLL-CLOSED': 'show-detail',
  'MEP-HR-PAYROLL-NOT-REVERSIBLE': 'show-detail',
  'MEP-HR-PAYROLL-PAID': 'show-detail',
  'MEP-HR-ADVANCE-INVALID': 'show-detail',
  'MEP-HR-PAYOUT-INVALID': 'show-detail',
  'MEP-HR-PAYABLE-NOT-OPEN': 'show-detail',
  'MEP-HR-PAYEE-CHANGED': 'show-detail',
  'MEP-HR-CONTRIBUTION-EXCEEDS': 'show-detail',
  'MEP-QMS-PLAN-INVALID': 'show-detail',
  'MEP-QMS-PLAN-INVALID-STATE': 'show-detail',
  'MEP-QMS-INSPECTION-INVALID': 'show-detail',
  'MEP-QMS-INSPECTION-CONCLUDED': 'show-detail',
  'MEP-QMS-INSPECTION-REQUIRED': 'show-detail',
  'MEP-QMS-NCR-INVALID': 'show-detail',
  'MEP-BI-UNAVAILABLE': 'busy-retry',
  'MEP-BI-TOO-LARGE': 'show-detail',
  'MEP-MNT-CODE-TAKEN': 'show-detail',
  'MEP-MNT-EQUIPMENT-INVALID': 'show-detail',
  'MEP-MNT-EQUIPMENT-IN-USE': 'show-detail',
  'MEP-MNT-METER-READING-INVALID': 'show-detail',
  'MEP-MNT-PLAN-INVALID': 'show-detail',
  'MEP-MNT-ORDER-INVALID': 'show-detail',
  'MEP-MNT-ORDER-ALREADY-OPEN': 'show-detail',
  'MEP-MNT-ORDER-CLOSED': 'show-detail',
  'MEP-MNT-ORDER-IN-USE': 'show-detail',
  'MEP-MNT-PARTS-INVALID': 'show-detail',
  'MEP-MNT-PARTS-EXCEEDED': 'show-detail',
  'MEP-MNT-SERVICE-INVALID': 'show-detail',
  'MEP-MNT-SERVICE-TAKEN': 'show-detail',
  'MEP-MNT-DOWNTIME-INVALID': 'show-detail',
  'MEP-MNT-DOWNTIME-OVERLAP': 'show-detail',
  'MEP-MNT-DOWNTIME-CANCELLED': 'show-detail',
  'MEP-WEB-NETWORK': 'busy-retry',
  'MEP-WEB-UNEXPECTED': 'show-detail',
};

/** Mã có trong bảng không (`Object.hasOwn`, để `constructor`, `__proto__` không lọt). */
export function isKnownErrorCode(code: string): boolean {
  return Object.hasOwn(ERROR_POLICY, code);
}

/**
 * Cách xử lý của một lỗi. Mã có trong bảng (trừ `MEP-WEB-UNEXPECTED`) theo bảng. `MEP-WEB-UNEXPECTED` (thân không
 * phải `problem+json`: HTML của proxy/LB) và mã lạ (module mới hơn giao diện) xét **status trước**: 401 `relogin`,
 * 403 `forbidden`, 404 `not-found`, 502/503/504 `busy-retry`, còn lại `show-detail` (5xx lạ: `ErrorPresenter` dùng
 * câu chung thay vì `detail`).
 *
 * 502/503/504 phải là `busy-retry`: với `POST` ghi, cổng có thể trả 504 **sau khi** lõi đã commit; chỉ khi có nút
 * "Thử lại" gọi `IdempotentCommand.retry()` (cùng khóa) người dùng mới không phải bấm lại nút gửi (khóa mới, ghi trùng).
 */
export function policyKindFor(error: ApiError): ErrorPolicyKind {
  if (isKnownErrorCode(error.code) && error.code !== ErrorCodes.UNEXPECTED) {
    return ERROR_POLICY[error.code] as ErrorPolicyKind;
  }
  switch (error.status) {
    case 401:
      return 'relogin';
    case 403:
      return 'forbidden';
    case 404:
      return 'not-found';
    case 502:
    case 503:
    case 504:
      return 'busy-retry';
    default:
      return 'show-detail';
  }
}
