import type { MepPasteColumn } from '@ui';
import { MAX_NUMBER } from './shown-lines';

/** Các cột số hay gặp khi dán dòng hàng từ bảng tính; khoảng giá trị khớp ô nhập của các form mua, bán, kho. */
export const PASTE_QUANTITY: MepPasteColumn = {
  field: 'quantity',
  header: 'Số lượng',
  scale: 4,
  required: true,
  min: '0.0001',
  max: MAX_NUMBER,
};
export const PASTE_UNIT_PRICE: MepPasteColumn = {
  field: 'unitPrice',
  header: 'Đơn giá',
  scale: 4,
  min: '0',
  max: MAX_NUMBER,
};
export const PASTE_DISCOUNT_PERCENT: MepPasteColumn = {
  field: 'discountPercent',
  header: 'Chiết khấu %',
  scale: 4,
  min: '0',
  max: '100',
};
export const PASTE_DISCOUNT_AMOUNT: MepPasteColumn = {
  field: 'discountAmount',
  header: 'Chiết khấu (đ)',
  scale: 0,
  min: '0',
  max: MAX_NUMBER,
};
