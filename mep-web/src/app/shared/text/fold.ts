/** Bỏ dấu và hoa thường, như `plt.fold` ở lõi: "Đơn Bán" thành "don ban". */
export function fold(text: string): string {
  return text.normalize('NFD').replace(/\p{M}/gu, '').replace(/[đĐ]/g, 'd').toLowerCase();
}

/** Có đủ mọi từ của `query` trong `text`, không xét dấu, hoa thường, thứ tự. Dùng cho dữ liệu đã tải đủ về trình duyệt. */
export function matchesText(text: string, query: string): boolean {
  const target = fold(text);
  return fold(query)
    .split(/\s+/)
    .every((word) => target.includes(word));
}
