export const STARTUP_ERROR_MESSAGE =
  'Không khởi động được ứng dụng: không tải được cấu hình chạy. Hãy tải lại trang hoặc liên hệ quản trị hệ thống.';

/**
 * Hiện thông báo lỗi khởi động thay cho toàn bộ `body`. Thông báo cố định, đặt bằng `textContent` (không phải HTML),
 * không nhận nội dung lỗi từ bên ngoài nên không có đường XSS qua thông điệp lỗi.
 */
export function renderStartupError(doc: Document): void {
  const notice = doc.createElement('p');
  notice.setAttribute('role', 'alert');
  notice.textContent = STARTUP_ERROR_MESSAGE;
  notice.style.padding = '2rem';
  notice.style.fontFamily = 'sans-serif';
  doc.body.replaceChildren(notice);
}
