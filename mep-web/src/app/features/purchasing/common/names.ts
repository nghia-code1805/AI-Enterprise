import type { ReceiptLineState, RfqStatus } from '@api/generated';
import type { MepTagView } from '@ui';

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

/** Bước còn thiếu của một lần nhận hàng. */
export const RECEIPT_STATE: Readonly<Record<ReceiptLineState, MepTagView>> = {
  AWAITING_INVOICE: { label: 'Chờ hóa đơn', tone: 'waiting' },
  AWAITING_RETURN: { label: 'Chờ xuất trả hàng', tone: 'waiting' },
  AWAITING_CREDIT_NOTE: { label: 'Chờ hóa đơn điều chỉnh', tone: 'waiting' },
};
