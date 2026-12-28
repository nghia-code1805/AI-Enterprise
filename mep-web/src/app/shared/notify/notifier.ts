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

/** Ô ý kiến của hộp thoại hỏi. Độ dài tính sau khi cắt khoảng trắng. */
export interface QuestionComment {
  label: string;
  /** Bắt buộc nhập mới bấm đồng ý được; mặc định tùy chọn. */
  required?: boolean;
  minLength?: number;
  /** Mặc định 500, bằng giới hạn của lõi. */
  maxLength?: number;
}

/** Một câu hỏi trước khi làm một việc. Mọi chuỗi là văn bản thuần. */
export interface Question {
  title: string;
  message?: string;
  /** Chữ trên nút đồng ý, là động từ của việc sắp làm: "Duyệt", "Xóa nháp". */
  acceptLabel: string;
  /** Mặc định "Quay lại". */
  rejectLabel?: string;
  /** Việc không lấy lại được: nút đồng ý màu đỏ. */
  danger?: boolean;
  comment?: QuestionComment;
}

/** Người dùng đồng ý; `comment` là ý kiến đã cắt khoảng trắng, `null` khi trống hoặc hộp thoại không có ô ý kiến. */
export interface QuestionAnswer {
  comment: string | null;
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
  /**
   * Hỏi trước khi làm một việc, có thể kèm ô ý kiến. Phát đúng một giá trị rồi hoàn tất: câu trả lời khi đồng ý, `null` khi quay
   * lại (nút, phím `Esc`). Đang có câu hỏi khác mở thì câu đó được coi là quay lại.
   */
  abstract ask(question: Question): Observable<QuestionAnswer | null>;
}
