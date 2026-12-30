import Decimal from 'decimal.js';

/**
 * Số thập phân dạng chuỗi thường, như JSON của lõi: `"1250000"`, `"12.5000"`, `"-0.0001"`.
 *
 * Không brand: JSON đi vào là chuỗi thường và brand buộc ép kiểu ở mọi nơi nhận. Chốt chặn là luật ESLint
 * `mep/no-number-coercion` (cấm `Number`, `parseFloat`, `parseInt`, `+x` ngoài thư mục này).
 */
export type DecimalString = string;

/**
 * Bản sao riêng của decimal.js, để không đụng cấu hình toàn cục: 40 chữ số có nghĩa (`sum` và `multiply` tính ở bản
 * rộng và ném lỗi nếu kết quả vượt 40 chữ số, nên không phép nào âm thầm mất chữ số), làm tròn `HALF_UP` khớp
 * ADR 0015 (nửa thì làm tròn ra xa số không, như `RoundingMode.HALF_UP` của Java), không dùng ký pháp khoa học
 * trong phạm vi 10^±40.
 */
const D = Decimal.clone({ precision: 40, rounding: Decimal.ROUND_HALF_UP, toExpNeg: -40, toExpPos: 40 });

/** Số chữ số có nghĩa tối đa của kết quả `sum` và `multiply`: vượt thì ném lỗi, không làm tròn thầm lặng. */
const MAX_SIGNIFICANT_DIGITS = 40;

/** Bản rộng chỉ để tính `sum`/`multiply` đủ chính xác rồi kiểm số chữ số có nghĩa của kết quả. */
const Wide = Decimal.clone({ precision: 500, rounding: Decimal.ROUND_HALF_UP, toExpNeg: -500, toExpPos: 500 });

/** Chuỗi decimal chuẩn của lõi: dấu `-` tùy chọn, chữ số, phần lẻ tùy chọn; không `+`, khoảng trắng, `1e3`, `1.`, `.5`. */
const DECIMAL_PATTERN = /^-?\d+(\.\d+)?$/;

/** Trả `true` khi chuỗi là số thập phân hợp lệ (`-0` hợp lệ và có giá trị 0). */
export function isValidDecimal(text: string): text is DecimalString {
  return DECIMAL_PATTERN.test(text);
}

function invalid(text: string): Error {
  return new Error(`"${text}" không phải số thập phân hợp lệ.`);
}

/** Bỏ dấu âm của số không (`-0`, `-0.0000`): lõi và giao diện không bao giờ hiện `-0`. */
function withoutNegativeZero(text: string): DecimalString {
  return /^-0(\.0+)?$/.test(text) ? text.slice(1) : text;
}

/** Chuỗi decimal không ký pháp khoa học, không `-0`. */
function plain(value: Decimal): DecimalString {
  return withoutNegativeZero(value.toFixed());
}

/** Đọc một chuỗi decimal thành đối tượng tính toán của decimal.js. Ném lỗi khi chuỗi không hợp lệ. */
export function dec(value: DecimalString): Decimal {
  if (!isValidDecimal(value)) throw invalid(value);
  return new D(value);
}

/** Đọc chuỗi hợp lệ thành số của bản rộng (tính không mất chữ số). */
function wide(value: DecimalString): Decimal {
  if (!isValidDecimal(value)) throw invalid(value);
  return new Wide(value);
}

/** Kết quả tính chính xác; ném lỗi khi có quá 40 chữ số có nghĩa (tính cả chữ số 0 cuối của số nguyên). */
function exactResult(result: Decimal): DecimalString {
  if (result.sd(true) > MAX_SIGNIFICANT_DIGITS) {
    throw new Error(`Kết quả có quá ${String(MAX_SIGNIFICANT_DIGITS)} chữ số có nghĩa, không thể tính chính xác.`);
  }
  return plain(result);
}

/**
 * Tổng chính xác (không làm tròn); danh sách rỗng là `'0'`. Ném lỗi khi tổng có quá 40 chữ số có nghĩa
 * (không bao giờ âm thầm mất chữ số).
 */
export function sum(values: readonly DecimalString[]): DecimalString {
  return exactResult(values.reduce((total, value) => total.plus(wide(value)), new Wide(0)));
}

/** Hiệu chính xác `a - b`, cùng giới hạn với `sum`. */
export function subtract(a: DecimalString, b: DecimalString): DecimalString {
  return exactResult(wide(a).minus(wide(b)));
}

/**
 * Tích chính xác (không làm tròn); làm tròn là việc của chỗ gọi, một lần ở cuối (ADR 0015). Ném lỗi khi tích có
 * quá 40 chữ số có nghĩa (không bao giờ âm thầm mất chữ số).
 */
export function multiply(a: DecimalString, b: DecimalString): DecimalString {
  return exactResult(wide(a).times(wide(b)));
}

/**
 * Làm tròn `HALF_UP` về đúng `scale` chữ số thập phân, như `BigDecimal.setScale(scale, HALF_UP)`:
 * `roundHalfUp('2.5', 0)` là `'3'`, `'-2.5'` là `'-3'`, `('1.5', 4)` là `'1.5000'`.
 */
export function roundHalfUp(value: DecimalString, scale: number): DecimalString {
  if (!Number.isInteger(scale) || scale < 0) {
    throw new Error(`Scale phải là số nguyên không âm, nhận ${String(scale)}.`);
  }
  return withoutNegativeZero(dec(value).toFixed(scale, Decimal.ROUND_HALF_UP));
}

/**
 * Thương làm tròn `HALF_UP` về `scale` chữ số thập phân, như `Amounts.divide` của lõi. Chia cho 0 thì ném lỗi: nơi gọi tự xét trước.
 */
export function divide(a: DecimalString, b: DecimalString, scale: number): DecimalString {
  if (!Number.isInteger(scale) || scale < 0) {
    throw new Error(`Scale phải là số nguyên không âm, nhận ${String(scale)}.`);
  }
  if (dec(b).isZero()) {
    throw new Error('Không chia được cho 0.');
  }
  return withoutNegativeZero(wide(a).dividedBy(wide(b)).toFixed(scale, Decimal.ROUND_HALF_UP));
}

/** So sánh theo giá trị: `-1` khi `a < b`, `0` khi bằng, `1` khi `a > b`. */
export function compare(a: DecimalString, b: DecimalString): -1 | 0 | 1 {
  return dec(a).comparedTo(dec(b)) as -1 | 0 | 1;
}

/**
 * Số vi-VN: nhóm nghìn bằng dấu chấm đúng ba chữ số, dấu phẩy thập phân. Nhóm đầu không bắt đầu bằng 0: `0.125`
 * (gõ kiểu en-US) không được đọc thành `125`.
 */
const VI_INPUT_PATTERN = /^(-?)([1-9]\d{0,2}(?:\.\d{3})+|\d+)(?:,(\d+))?$/;

/**
 * Đọc số người dùng gõ theo kiểu vi-VN (`1.250.000,5`) thành chuỗi decimal (`'1250000.5'`); `null` khi không đọc được.
 *
 * Dấu chấm chỉ được là dấu nhóm nghìn (đúng ba chữ số sau nó): `1.250` là `1250`, còn `12.5` và `1.2345` bị từ chối
 * thay vì đoán, vì gõ nhầm kiểu en-US mà đọc thành số khác thì sai tiền không ai hay. Phần lẻ giữ nguyên số chữ số đã gõ.
 */
export function parseViDecimalInput(input: string): DecimalString | null {
  const match = VI_INPUT_PATTERN.exec(input.trim());
  if (match === null) return null;
  const [, sign = '', grouped = '', fraction] = match;
  const integer = grouped.replaceAll('.', '').replace(/^0+(?=\d)/, '');
  return withoutNegativeZero(`${sign}${integer}${fraction === undefined ? '' : `.${fraction}`}`);
}

/** Dấu thập phân của một bảng tính: theo cài đặt vùng của máy đã chép. */
export type DecimalMark = ',' | '.';

/**
 * Đọc số chép từ bảng tính khi đã biết dấu thập phân; dấu kia là dấu nhóm nghìn. Bỏ khoảng trắng, `₫`, `đ`, `VND` và `%` mà bảng tính hiện
 * kèm. `null` khi không đọc được.
 */
export function parsePastedDecimal(text: string, mark: DecimalMark): DecimalString | null {
  const bare = text.replace(/[\s₫đ%]|vnd/giu, '');
  return parseViDecimalInput(mark === ',' ? bare : bare.replace(/[.,]/g, (char) => (char === '.' ? ',' : '.')));
}
