import { Observable } from 'rxjs';

/** Nút hành động trong thông báo (ví dụ "Thử lại", "Tải lại"). */
export interface NotifyAction {
  label: string;
  run: () => void;
}

export interface ErrorNotice {
  title: string;
  /** Văn bản thuần: bản cài đặt phải hiển thị như văn bản (không `innerHTML`). */
  detail: string;
  /** Mã truy vết cho người dùng đọc cho bộ phận hỗ trợ; có thì phải hiện. */
  traceId?: string;
  actions?: readonly NotifyAction[];
}

export interface InfoNotice {
  title: string;
  detail?: string;
}

/**
 * Cổng thông báo của giao diện. `core` chỉ biết lớp trừu tượng này; bản cài đặt dùng PrimeNG (toast, hộp thoại) nằm ở
 * `shared/ui` (`MepNotifier`) và được cấp qua `{ provide: Notifier, useClass: MepNotifier }` trong `provideMepUi()`.
 */
export abstract class Notifier {
  abstract error(notice: ErrorNotice): void;
  abstract info(notice: InfoNotice): void;
  /** Hộp thoại "Dữ liệu đã bị người khác sửa"; phát đúng một giá trị rồi hoàn tất. */
  abstract confirmConflict(notice: { detail: string; traceId?: string }): Observable<'reload' | 'cancel'>;
}
