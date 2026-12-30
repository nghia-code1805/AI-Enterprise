import type { GoodsReceiptLineView } from '@api/generated';
import { subtract } from '@shared/decimal/decimal';
import { formatQuantity } from '@shared/format';

/** Số đã lên hóa đơn mà hàng không còn giữ và chưa được giảm công nợ: phần chờ hóa đơn điều chỉnh. Số dương khi đang chờ. */
export const awaitingCredit = (line: GoodsReceiptLineView): string =>
  subtract(subtract(line.invoicedQuantity, line.creditedQuantity), subtract(line.baseQuantity, line.returnedQuantity));

/** Câu nói lần nhận hàng còn thiếu bước nào, theo số lượng (thiết kế C2 mục 6.1). */
export function missingStep(line: GoodsReceiptLineView): string {
  const open = awaitingCredit(line);
  switch (line.state) {
    case 'AWAITING_INVOICE':
      return `Chờ hóa đơn cho ${formatQuantity(subtract('0', open))}`;
    case 'AWAITING_RETURN':
      return `Đã giảm công nợ ${formatQuantity(line.creditedQuantity)}, chờ xuất trả ${formatQuantity(subtract(line.creditedQuantity, line.returnedQuantity))}`;
    case 'AWAITING_CREDIT_NOTE':
      return `Đã trả ${formatQuantity(line.returnedQuantity)}, chờ hóa đơn điều chỉnh cho ${formatQuantity(open)}`;
    default:
      return 'Đủ chứng từ';
  }
}
