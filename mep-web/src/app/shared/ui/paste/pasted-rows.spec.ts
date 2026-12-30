import type { ItemByCodeView } from '@api/generated';
import { checkRows, codesOf, findMark, MepPasteColumn, readRows, splitCells } from './pasted-rows';

const QUANTITY: MepPasteColumn = {
  field: 'quantity',
  header: 'Số lượng',
  scale: 4,
  required: true,
  min: '0.0001',
  max: '999999999999999',
};
const PRICE: MepPasteColumn = { field: 'unitPrice', header: 'Đơn giá', scale: 4, min: '0', max: '999999999999999' };
const DISCOUNT: MepPasteColumn = { field: 'discount', header: 'Chiết khấu (đ)', scale: 0, min: '0', max: '1000000' };
const COLUMNS = [QUANTITY, PRICE, DISCOUNT];

const entry = (code: string, extra: Partial<ItemByCodeView['item']> = {}): ItemByCodeView => ({
  item: { id: `id-${code}`, code, name: `Hàng ${code}`, status: 'ACTIVE', baseUomId: 'cai', ...extra } as never,
  uoms: [
    { id: 'thung', code: 'THUNG', name: 'Thùng', inactive: false },
    { id: 'cai', code: 'CAI', name: 'Cái', inactive: false },
  ],
});

describe('splitCells', () => {
  it('tách theo tab và xuống dòng của Windows, Mac; bỏ dòng trống; ô có xuống dòng nằm trong dấu nháy', () => {
    expect(splitCells('A\tb\r\n\r\n\t\r\n"C ""x""\nd"\te\r\n').map(({ cells }) => cells)).toEqual([
      ['A', 'b'],
      ['C "x" d', 'e'],
    ]);
    expect(splitCells('')).toEqual([]);
    // Dấu nháy giữa ô là chữ thường: ống 2".
    expect(splitCells('ONG-2"\tCái').map(({ cells }) => cells)).toEqual([['ONG-2"', 'Cái']]);
  });

  it('giữ nguyên văn từng dòng để trả lại chỗ cần sửa', () => {
    expect(splitCells(' A \t1\nB\t2').map(({ text }) => text)).toEqual([' A \t1', 'B\t2']);
  });
});

describe('readRows', () => {
  it('bỏ dòng tiêu đề, giữ số dòng của vùng dán; cột thừa không đọc', () => {
    const rows = readRows('Mã\tĐVT\tSố lượng\tĐơn giá\nGHE\tCái\t2\t100\t\tghi chú', COLUMNS);
    expect(rows).toEqual([
      { no: 2, text: 'GHE\tCái\t2\t100\t\tghi chú', code: 'GHE', unit: 'Cái', numbers: ['2', '100', ''] },
    ]);
  });

  it('dòng đầu thiếu số lượng không phải là tiêu đề', () => {
    expect(readRows('GHE\tCái\nBAN\tCái\t1', COLUMNS)).toHaveLength(2);
  });
});

describe('findMark', () => {
  const mark = (...cells: string[]) =>
    findMark(cells.map((cell) => ({ no: 1, text: '', code: '', unit: '', numbers: [cell] })));

  it('1.250 đọc được hai cách thì hỏi; có một ô chỉ đọc được một cách thì cả bảng theo ô đó', () => {
    expect(mark('1.250')).toEqual({ ask: '1.250' });
    expect(mark('1,250')).toEqual({ ask: '1,250' });
    expect(mark('1.250', '2,5')).toEqual({ mark: ',' });
    expect(mark('1.250', '2.5')).toEqual({ mark: '.' });
    expect(mark('1.250', '1.250.000')).toEqual({ mark: ',' });
    expect(mark('1,250', '1,250,000 ₫')).toEqual({ mark: '.' });
  });

  it('không có số nào mập mờ thì không hỏi; hai kiểu lẫn nhau mà có số mập mờ thì hỏi', () => {
    expect(mark('5', '12', '')).toEqual({ mark: ',' });
    expect(mark('1.5', '1,5')).toEqual({ mark: ',' });
    expect(mark('1.5', '1,5', '1.250')).toEqual({ ask: '1.250' });
  });
});

describe('checkRows', () => {
  const check = (text: string, mark: ',' | '.' = ',', found = [entry('GHE'), entry('CU', { status: 'INACTIVE' })]) =>
    checkRows(readRows(text, COLUMNS), found, COLUMNS, mark, ({ code }) => (code === 'DV' ? 'Dịch vụ.' : null));

  it('mã và đơn vị không phân biệt hoa thường; đơn vị trống là đơn vị cơ sở; tiền hiện kèm ký hiệu vẫn đọc được', () => {
    const rows = check('ghe\tTHÙNG\t1.250,5\t1.200 ₫\nGHE\t\t3\nGHE\tcai\t1');
    expect(rows.map(({ line }) => line)).toEqual([
      { itemId: 'id-GHE', uomId: 'thung', values: { quantity: '1250.5', unitPrice: '1200', discount: null } },
      { itemId: 'id-GHE', uomId: 'cai', values: { quantity: '3', unitPrice: null, discount: null } },
      { itemId: 'id-GHE', uomId: 'cai', values: { quantity: '1', unitPrice: null, discount: null } },
    ]);
  });

  it('nói rõ từng dòng sai chỗ nào', () => {
    const rows = check(
      [
        '\tCái\t1',
        'LA\tCái\t1',
        'CU\tCái\t1',
        'GHE\tMét\t1',
        'GHE\tCái\t',
        'GHE\tCái\thai',
        'GHE\tCái\t0',
        'GHE\tCái\t1,23456',
        'GHE\tCái\t1\t1\t1,5',
      ].join('\n'),
    );
    expect(rows.every(({ line }) => line === null)).toBe(true);
    expect(rows.map(({ problem }) => problem)).toEqual([
      'Thiếu mã hàng.',
      'Không có mặt hàng mã LA.',
      'Mặt hàng đã ngừng dùng.',
      'Không có đơn vị tính Mét. Dùng được: Thùng, Cái.',
      'Thiếu số lượng.',
      'Số lượng “hai” không phải là số.',
      'Số lượng 0 nằm ngoài khoảng cho phép.',
      'Số lượng có quá 4 số lẻ.',
      'Chiết khấu (đ) phải là số nguyên.',
    ]);
    expect(check('DV\t\t1', ',', [entry('DV')])[0]?.problem).toBe('Dịch vụ.');
  });

  it('theo dấu chấm thập phân thì 1.250 là 1,25', () => {
    expect(check('GHE\t\t1.250', '.')[0]?.line?.values['quantity']).toBe('1.250');
    expect(check('GHE\t\t1.250', ',')[0]?.line?.values['quantity']).toBe('1250');
  });
});

it('codesOf bỏ mã trùng, mã trống và mã quá dài', () => {
  expect(codesOf(readRows(`GHE\t\t1\nghe\t\t2\n\tCái\t1\n${'X'.repeat(51)}\t\t1`, COLUMNS))).toEqual(['ghe']);
});
