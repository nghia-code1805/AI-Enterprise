import { refuseSheet, sheetContentType } from './index';

const file = (name: string, size = 10): File => {
  const made = new File(['a'], name);
  Object.defineProperty(made, 'size', { value: size });
  return made;
};

describe('tệp bảng tính người dùng chọn', () => {
  it('nhận .xlsx và .csv, không phân biệt hoa thường', () => {
    expect(refuseSheet(file('a.xlsx'), 1)).toBeNull();
    expect(refuseSheet(file('A.CSV'), 1)).toBeNull();
    expect(sheetContentType('A.CSV')).toBe('text/csv');
    expect(sheetContentType('a.xlsx')).toContain('spreadsheetml');
  });

  it('nói rõ vì sao từ chối: dạng cũ, dạng khác, rỗng, quá lớn', () => {
    expect(refuseSheet(file('a.xls'), 1)).toContain('.xls');
    expect(refuseSheet(file('a.pdf'), 1)).not.toBeNull();
    expect(refuseSheet(file('a.csv', 1024 * 1024), 1)).toBeNull();
    expect(refuseSheet(file('a.csv', 1024 * 1024 + 1), 1)).toContain('1 MB');
  });
});
