/** Lưu tệp vào máy người dùng; lõi không đặt tên tệp thì dùng `fallbackName`. */
export function saveFile(
  document: Document,
  file: { blob: Blob; fileName: string | null },
  fallbackName: string,
): void {
  const url = URL.createObjectURL(file.blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = file.fileName ?? fallbackName;
  link.click();
  // Trình duyệt đọc nội dung sau cú bấm: thu hồi ngay thì vài trình duyệt lưu ra tệp rỗng.
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}
