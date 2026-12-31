import type { ClearingKind, ClearingStatus, LedgerSource, PartnerType } from '@api/generated';
import type { MepTagView } from '@ui';

export const PARTNER_NAME: Readonly<Record<PartnerType, string>> = {
  CUSTOMER: 'Khách hàng',
  SUPPLIER: 'Nhà cung cấp',
};

/** Bút toán do đâu mà có. */
export const LEDGER_SOURCE: Readonly<Record<LedgerSource, string>> = {
  MANUAL: 'Chứng từ kế toán',
  EVENT: 'Tự hạch toán',
  OPENING: 'Số dư đầu kỳ',
  CLOSING: 'Kết chuyển',
  COSTING: 'Giá thành',
  COSTING_LATE: 'Giá thành, phần hàng đã rời kho',
};

export const CLEARING_KIND: Readonly<Record<ClearingKind, string>> = {
  REFERENCE: 'Tự khớp theo chứng từ',
  REVERSAL: 'Khớp với bút toán đảo',
  MANUAL: 'Khớp tay',
  NETTING: 'Bù trừ công nợ',
};

export const CLEARING_STATUS: Readonly<Record<ClearingStatus, MepTagView>> = {
  ACTIVE: { label: 'Còn hiệu lực', tone: 'good' },
  CANCELLED: { label: 'Đã hủy', tone: 'neutral' },
};

/**
 * Tên của từng loại sự kiện mà kế toán tự hạch toán. Loại lạ (lõi mới hơn giao diện) hiện nguyên mã; `scripts/event-names.test.mjs` đối
 * chiếu với các loại lõi khai.
 */
export const EVENT_NAME: Readonly<Record<string, string>> = {
  'FA-ACQ': 'Hóa đơn mua tài sản cố định',
  'FA-ACQ-REV': 'Đảo hóa đơn mua tài sản cố định',
  'FIN-CUS-REF': 'Trả lại tiền cho khách hàng',
  'FIN-PAY': 'Chi tiền nhà cung cấp',
  'FIN-PAY-REV': 'Đảo phiếu chi',
  'FIN-RCV': 'Thu tiền khách hàng',
  'FIN-RCV-REV': 'Đảo phiếu thu',
  'FIN-SAL': 'Chi lương, tạm ứng, nộp bảo hiểm và thuế thu nhập cá nhân',
  'FIN-SAL-RET': 'Ngân hàng trả lại lương',
  'FIN-SUP-REF': 'Nhà cung cấp hoàn tiền',
  'FIN-TAX': 'Nộp thuế',
  'HR-INS': 'Trích bảo hiểm, thuế thu nhập cá nhân',
  'HR-INS-REV': 'Đảo trích bảo hiểm, thuế thu nhập cá nhân',
  'HR-PAY': 'Lương phải trả',
  'HR-PAY-REV': 'Đảo lương phải trả',
  'INV-ADJ': 'Chênh lệch kiểm kê kho',
  'INV-CSG-IN': 'Nhận hàng gửi bán về kho',
  'INV-CSG-OUT': 'Chuyển hàng đi gửi bán',
  'INV-OH': 'Xuất vật tư dùng chung',
  'INV-OH-REV': 'Đảo phiếu xuất vật tư dùng chung',
  'INV-TRF': 'Chuyển kho giữa hai đơn vị',
  'MFG-ISS': 'Xuất nguyên vật liệu cho lệnh sản xuất',
  'MFG-RCV': 'Nhập kho sản phẩm',
  'MFG-RCV-REV': 'Đảo phiếu nhập kho sản phẩm',
  'MFG-RET': 'Trả nguyên vật liệu về kho',
  'MFG-SCR': 'Nhập kho phế liệu',
  'MFG-SCR-REV': 'Đảo phiếu nhập kho phế liệu',
  'PUR-CN': 'Giảm công nợ nhà cung cấp',
  'PUR-CN-REV': 'Đảo giảm công nợ nhà cung cấp',
  'PUR-GR': 'Nhận hàng mua',
  'PUR-GR-REV': 'Đảo phiếu nhận hàng mua',
  'PUR-INV': 'Hóa đơn mua hàng hóa',
  'PUR-INV-REV': 'Đảo hóa đơn mua hàng hóa',
  'PUR-RET': 'Trả hàng nhà cung cấp',
  'PUR-RET-REV': 'Đảo phiếu trả hàng nhà cung cấp',
  'PUR-REVAL': 'Chia lại chênh lệch giá mua',
  'PUR-SVC': 'Hóa đơn mua dịch vụ',
  'PUR-SVC-REV': 'Đảo hóa đơn mua dịch vụ',
  'SAL-DLV': 'Giao hàng bán',
  'SAL-DLV-REV': 'Đảo phiếu giao hàng bán',
  'SAL-INV': 'Hóa đơn bán đã phát hành',
  'SAL-INV-REV': 'Hóa đơn bán đã bị thay thế',
  'SAL-OTH': 'Hóa đơn thu nhập khác',
  'SAL-RET': 'Hàng bán bị trả lại, giảm giá',
  'SAL-RET-GR': 'Nhập kho hàng bán bị trả lại',
  'SAL-RET-REV': 'Đảo phiếu nhập hàng bán bị trả lại',
};

/** Hạch toán bằng cách ghi ngược bút toán của chứng từ gốc nên không cần quy tắc (ADR 0067, 0068, 0069). */
export const MIRRORED_EVENTS: ReadonlySet<string> = new Set([
  'FA-ACQ-REV',
  'FIN-PAY-REV',
  'FIN-RCV-REV',
  'PUR-CN-REV',
  'PUR-INV-REV',
  'PUR-RET-REV',
  'PUR-SVC-REV',
  'SAL-INV-REV',
]);

export const eventName = (code: string): string =>
  Object.hasOwn(EVENT_NAME, code) ? (EVENT_NAME[code] ?? code) : code;
