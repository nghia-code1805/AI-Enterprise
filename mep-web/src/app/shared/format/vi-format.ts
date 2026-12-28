import { type DecimalString, roundHalfUp } from '../decimal/decimal';

/** Scale của tiền VND, số lượng và đơn giá (ADR 0015, mục 9.4 đặc tả). */
const VND_SCALE = 0;
const QUANTITY_SCALE = 4;
const UNIT_PRICE_SCALE = 4;
/** Hệ số quy đổi đơn vị tính (`md.uom_conversion.factor`). */
const FACTOR_SCALE = 6;

/** Độ lệch giờ Việt Nam so với UTC (+0700, không có giờ mùa hè). */
const VN_OFFSET_MS = 7 * 60 * 60 * 1000;

const formatters = new Map<number, Intl.NumberFormat>();

/** `Intl.NumberFormat('vi-VN')` với 0 đến `maxFractionDigits` số lẻ (số lẻ thừa không hiện). */
function numberFormat(maxFractionDigits: number): Intl.NumberFormat {
  let formatter = formatters.get(maxFractionDigits);
  if (formatter === undefined) {
    formatter = new Intl.NumberFormat('vi-VN', { minimumFractionDigits: 0, maximumFractionDigits: maxFractionDigits });
    formatters.set(maxFractionDigits, formatter);
  }
  return formatter;
}

/**
 * Làm tròn `HALF_UP` bằng decimal.js (một chỗ duy nhất, ADR 0015) rồi mới nhờ Intl nhóm nghìn: Intl nhận **chuỗi** nên
 * số 20 chữ số không đi qua số thực của JavaScript, và Intl không còn phải làm tròn nên không phụ thuộc chế độ làm tròn
 * mặc định của ICU trên từng trình duyệt.
 */
function formatDecimal(value: DecimalString, scale: number): string {
  // `Intl.NumberFormat.format` nhận chuỗi thập phân (NumberFormat v3: Chrome 106, Firefox 116, Safari 15.4)
  // nhưng kiểu lib của TypeScript chỉ khai `number | bigint`.
  return numberFormat(scale).format(roundHalfUp(value, scale) as unknown as number);
}

/** Tiền VND: không số lẻ, nhóm nghìn bằng dấu chấm (`'1250000'` là `'1.250.000'`), làm tròn `HALF_UP`. */
export function formatVnd(value: DecimalString): string {
  return formatDecimal(value, VND_SCALE);
}

/** Số lượng: tối đa 4 số lẻ, dấu phẩy thập phân, bỏ số 0 thừa (`'12.5000'` là `'12,5'`), làm tròn `HALF_UP`. */
export function formatQuantity(value: DecimalString): string {
  return formatDecimal(value, QUANTITY_SCALE);
}

/** Hệ số quy đổi đơn vị tính: tối đa 6 số lẻ, bỏ số 0 thừa. */
export function formatFactor(value: DecimalString): string {
  return formatDecimal(value, FACTOR_SCALE);
}

/** Đơn giá: tối đa 4 số lẻ, bỏ số 0 thừa, làm tròn `HALF_UP`. */
export function formatUnitPrice(value: DecimalString): string {
  return formatDecimal(value, UNIT_PRICE_SCALE);
}

const DATE_ONLY = /^(\d{4})-(\d{2})-(\d{2})$/;
const INSTANT = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(Z|[+-]\d{2}:?\d{2})$/;

function pad(value: number, length = 2): string {
  return String(value).padStart(length, '0');
}

function invalidDate(value: string): Error {
  return new Error(`"${value}" không phải ngày giờ ISO-8601 có múi giờ hoặc ngày không kèm giờ.`);
}

/**
 * Hiển thị ngày giờ theo giờ Việt Nam (+0700), độc lập với múi giờ của máy: `'date'` là `dd/MM/yyyy`, `'datetime'`
 * là `dd/MM/yyyy HH:mm`. Nhận thời điểm ISO-8601 có múi giờ (`Z` hay `+07:00`, kiểu `Instant` và `OffsetDateTime` của
 * lõi) hoặc ngày không kèm giờ (`2026-12-01`, kiểu `LocalDate`: giữ nguyên ngày, không dịch múi giờ). Chuỗi có giờ mà
 * không kèm múi giờ bị từ chối vì không biết nó thuộc múi giờ nào.
 */
export function formatViDate(value: string, mode: 'date' | 'datetime' = 'date'): string {
  const dateOnly = DATE_ONLY.exec(value);
  if (dateOnly) {
    const [, year = '', month = '', day = ''] = dateOnly;
    const wall = new Date(`${value}T00:00:00Z`);
    // Ngày không có thật (2026-02-30, tháng 13) hoặc bị Date cuộn sang tháng sau: so lại với đầu vào.
    if (Number.isNaN(wall.getTime()) || formatWall(wall, 'date') !== `${day}/${month}/${year}`)
      throw invalidDate(value);
    return formatWall(wall, mode);
  }

  const zone = INSTANT.exec(value)?.[1];
  if (zone === undefined) throw invalidDate(value);
  // Phần ngày giờ viết theo múi giờ của chuỗi phải có thật: Date cuộn `2026-02-30` sang 2 tháng 3 nên đọc cùng phần
  // đó như UTC rồi so lại, như nhánh ngày không kèm giờ.
  const local = value.slice(0, 16);
  const localAsUtc = new Date(`${local}:00Z`);
  if (Number.isNaN(localAsUtc.getTime()) || formatWall(localAsUtc, 'datetime') !== reorder(local)) {
    throw invalidDate(value);
  }
  // Date.parse chỉ chắc chắn nhận độ lệch có dấu hai chấm (`+07:00`, không phải `+0700`) và phần giây lẻ tối đa
  // 3 chữ số (Safari, Firefox có thể trả Invalid Date với nhiều hơn): cắt bớt, không làm tròn.
  const withColon = /^[+-]\d{4}$/.test(zone) ? `${value.slice(0, -2)}:${value.slice(-2)}` : value;
  const instant = new Date(withColon.replace(/(\.\d{3})\d+/, '$1'));
  if (Number.isNaN(instant.getTime())) throw invalidDate(value);
  return formatWall(new Date(instant.getTime() + VN_OFFSET_MS), mode);
}

/** `yyyy-MM-ddTHH:mm` thành `dd/MM/yyyy HH:mm` (chỉ để so sánh với kết quả định dạng lại). */
function reorder(local: string): string {
  return `${local.slice(8, 10)}/${local.slice(5, 7)}/${local.slice(0, 4)} ${local.slice(11, 16)}`;
}

function formatTime(wall: Date): string {
  return `${pad(wall.getUTCHours())}:${pad(wall.getUTCMinutes())}`;
}

/** Đọc các trường UTC của `wall` (đã cộng độ lệch +0700), nên không phụ thuộc múi giờ của máy. */
function formatWall(wall: Date, mode: 'date' | 'datetime'): string {
  const date = `${pad(wall.getUTCDate())}/${pad(wall.getUTCMonth() + 1)}/${pad(wall.getUTCFullYear(), 4)}`;
  return mode === 'date' ? date : `${date} ${formatTime(wall)}`;
}
