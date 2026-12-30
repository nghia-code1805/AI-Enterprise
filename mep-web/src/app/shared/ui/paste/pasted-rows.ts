import type { ItemByCodeView } from '@api/generated';
import { compare, DecimalMark, DecimalString, parsePastedDecimal } from '@shared/decimal/decimal';

/** Một cột số của vùng dán, đứng sau hai cột mã hàng và đơn vị tính theo đúng thứ tự khai. */
export interface MepPasteColumn {
  /** Tên của giá trị trong dòng trả về. */
  field: string;
  header: string;
  /** Số chữ số lẻ tối đa. */
  scale: number;
  required?: boolean;
  min: DecimalString;
  max: DecimalString;
}

/** Một dòng dùng được: mặt hàng, đơn vị tính và các số, trống là `null`. */
export interface MepPastedLine {
  itemId: string;
  uomId: string;
  values: Readonly<Record<string, DecimalString | null>>;
}

/** Một dòng của vùng dán, chưa kiểm. */
export interface RawRow {
  /** Số thứ tự trong vùng dán, tính cả dòng tiêu đề. */
  no: number;
  /** Nguyên văn, để giữ lại các dòng cần sửa. */
  text: string;
  code: string;
  unit: string;
  numbers: readonly string[];
}

/** Một dòng đã kiểm: có `line` là thêm được, có `problem` là không. */
export interface CheckedRow {
  raw: RawRow;
  name: string | null;
  unitName: string;
  numbers: readonly (DecimalString | null)[];
  line: MepPastedLine | null;
  problem: string | null;
}

/** Lõi không có mã mặt hàng nào dài hơn. */
const MAX_CODE = 50;

/**
 * Tách vùng chép từ bảng tính: dòng cách nhau bằng xuống dòng, ô cách nhau bằng tab. Ô có xuống dòng hay dấu nháy thì bảng tính bọc trong dấu
 * nháy kép và viết đôi dấu nháy bên trong.
 */
export function splitCells(text: string): { text: string; cells: string[] }[] {
  const rows: { text: string; cells: string[] }[] = [];
  const pattern = /(?:"((?:[^"]|"")*)"(?=[\t\r\n]|$)|([^\t\r\n]*))(\t|\r\n|\n|\r|$)/g;
  let cells: string[] = [];
  let start = 0;
  for (const match of text.matchAll(pattern)) {
    const [whole, quoted, plain = '', end] = match;
    cells.push((quoted?.replaceAll('""', '"') ?? plain).replace(/\s+/g, ' ').trim());
    if (end === '\t') {
      continue;
    }
    const until = match.index + whole.length;
    if (cells.some((cell) => cell !== '')) {
      rows.push({ text: text.slice(start, until).replace(/[\r\n]+$/, ''), cells });
    }
    cells = [];
    start = until;
    if (end === '') {
      break;
    }
  }
  return rows;
}

/** Đọc vùng dán thành các dòng, bỏ dòng tiêu đề: dòng đầu mà không cột số nào có chữ số. */
export function readRows(text: string, columns: readonly MepPasteColumn[]): RawRow[] {
  const rows = splitCells(text).map(({ text: raw, cells }, index) => ({
    no: index + 1,
    text: raw,
    code: cells[0] ?? '',
    unit: cells[1] ?? '',
    numbers: columns.map((_column, at) => cells[at + 2] ?? ''),
  }));
  const [first] = rows;
  const heading =
    first !== undefined && first.numbers.some((cell) => cell !== '') && first.numbers.every((cell) => !/\d/.test(cell));
  return heading ? rows.slice(1) : rows;
}

/** Dấu thập phân suy ra được từ chính các số đã dán, hoặc một số đọc được hai cách để hỏi người dùng. */
export type MarkFound = { mark: DecimalMark } | { ask: string };

/**
 * Một bảng tính chỉ dùng một dấu thập phân, nên một ô chỉ đọc được theo một cách (`1.250,5`) là đủ biết cho cả bảng. Không có ô nào như vậy
 * mà có ô đọc được hai cách (`1.250`) thì phải hỏi: đoán nhầm là sai một nghìn lần (TK-277).
 */
export function findMark(rows: readonly RawRow[]): MarkFound {
  let comma = false;
  let dot = false;
  let ambiguous: string | null = null;
  for (const cell of rows.flatMap(({ numbers }) => numbers)) {
    const withComma = parsePastedDecimal(cell, ',');
    const withDot = parsePastedDecimal(cell, '.');
    comma ||= withComma !== null && withDot === null;
    dot ||= withDot !== null && withComma === null;
    if (withComma !== null && withDot !== null && withComma !== withDot) {
      ambiguous ??= cell;
    }
  }
  return ambiguous === null || comma !== dot ? { mark: dot && !comma ? '.' : ',' } : { ask: ambiguous };
}

/** Các mã cần tra, không trùng. Mã quá dài thì chắc chắn không có. */
export const codesOf = (rows: readonly RawRow[]): string[] => [
  ...new Map(
    rows.filter(({ code }) => code !== '' && code.length <= MAX_CODE).map(({ code }) => [code.toLowerCase(), code]),
  ).values(),
];

/** Kiểm từng dòng theo mặt hàng đã tra. `refuse` trả lý do khi màn hình không nhận mặt hàng đó. */
export function checkRows(
  rows: readonly RawRow[],
  found: readonly ItemByCodeView[],
  columns: readonly MepPasteColumn[],
  mark: DecimalMark,
  refuse: (item: ItemByCodeView['item']) => string | null,
): CheckedRow[] {
  const items = new Map(found.map((entry) => [entry.item.code.toLowerCase(), entry]));
  return rows.map((raw) => {
    const entry = items.get(raw.code.toLowerCase());
    const unit = entry === undefined ? undefined : unitOf(entry, raw.unit);
    const numbers = raw.numbers.map((cell) => (cell === '' ? null : parsePastedDecimal(cell, mark)));
    const problem = problemOf(raw, entry, unit?.id, columns, numbers, refuse);
    return {
      raw,
      name: entry?.item.name ?? null,
      unitName: unit?.name ?? raw.unit,
      numbers,
      problem,
      line:
        problem !== null || entry === undefined || unit === undefined
          ? null
          : {
              itemId: entry.item.id,
              uomId: unit.id,
              values: Object.fromEntries(columns.map(({ field }, at) => [field, numbers[at] ?? null])),
            },
    };
  });
}

/** Trống thì là đơn vị cơ sở; so theo tên hoặc mã, không phân biệt hoa thường. */
function unitOf({ item, uoms }: ItemByCodeView, wanted: string): ItemByCodeView['uoms'][number] | undefined {
  const key = fold(wanted);
  return key === ''
    ? uoms.find(({ id }) => id === item.baseUomId)
    : uoms.find(({ code, name }) => fold(name) === key || fold(code ?? '') === key);
}

const fold = (text: string): string => text.normalize('NFC').toLowerCase();

function problemOf(
  raw: RawRow,
  entry: ItemByCodeView | undefined,
  unitId: string | undefined,
  columns: readonly MepPasteColumn[],
  numbers: readonly (DecimalString | null)[],
  refuse: (item: ItemByCodeView['item']) => string | null,
): string | null {
  if (raw.code === '') {
    return 'Thiếu mã hàng.';
  }
  if (entry === undefined) {
    return `Không có mặt hàng mã ${raw.code}.`;
  }
  if (entry.item.status !== 'ACTIVE') {
    return 'Mặt hàng đã ngừng dùng.';
  }
  const refused = refuse(entry.item);
  if (refused !== null) {
    return refused;
  }
  if (unitId === undefined) {
    return `Không có đơn vị tính ${raw.unit}. Dùng được: ${entry.uoms.map(({ name }) => name).join(', ')}.`;
  }
  for (const [at, column] of columns.entries()) {
    const problem = numberProblem(column, raw.numbers[at] ?? '', numbers[at] ?? null);
    if (problem !== null) {
      return problem;
    }
  }
  return null;
}

function numberProblem(
  { header, scale, required, min, max }: MepPasteColumn,
  cell: string,
  value: DecimalString | null,
): string | null {
  if (cell === '') {
    return required === true ? `Thiếu ${header.toLowerCase()}.` : null;
  }
  if (value === null) {
    return `${header} “${cell}” không phải là số.`;
  }
  const decimals = (value.split('.')[1] ?? '').replace(/0+$/, '').length;
  if (decimals > scale) {
    return scale === 0 ? `${header} phải là số nguyên.` : `${header} có quá ${String(scale)} số lẻ.`;
  }
  return compare(value, min) < 0 || compare(value, max) > 0 ? `${header} ${cell} nằm ngoài khoảng cho phép.` : null;
}
