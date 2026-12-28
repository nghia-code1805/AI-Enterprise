import { fold, matchesText } from '.';

describe('tìm chữ trên dữ liệu đã tải', () => {
  it('bỏ dấu, hoa thường và chữ đ', () => {
    expect(fold('Đơn BÁN Nhượng')).toBe('don ban nhuong');
  });

  it('đủ mọi từ, không xét thứ tự', () => {
    expect(matchesText('Duyệt đơn bán', 'ban duyet')).toBe(true);
    expect(matchesText('Duyệt đơn bán', '  ĐƠN ')).toBe(true);
    expect(matchesText('Duyệt đơn bán', 'don mua')).toBe(false);
    expect(matchesText('Duyệt đơn bán', '')).toBe(true);
  });
});
