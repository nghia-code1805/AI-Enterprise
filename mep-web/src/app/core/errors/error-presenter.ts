import { inject, Injectable, Injector } from '@angular/core';
import { ErrorNotice, Notifier, NotifyAction } from '@shared/notify/notifier';
import { ApiError, ErrorCodes, isApiError } from './api-error';
import { isKnownErrorCode, policyKindFor } from './error-policy';
import { UnauthorizedCoordinator } from './unauthorized-coordinator';

export interface PresentOptions {
  /** Tải lại bản ghi hiện tại (xung đột phiên bản, trạng thái chứng từ đổi). */
  reload?: () => void;
  /** Thử lại thao tác (ghi thì gọi `IdempotentCommand.retry()` để giữ cùng khóa). */
  retry?: () => void;
}

const GENERIC_DETAIL = 'Có lỗi xảy ra. Thử lại sau; nếu còn lặp lại, báo bộ phận hỗ trợ kèm mã truy vết.';
const PROGRAMMING_DETAIL =
  'Ứng dụng gửi yêu cầu chưa đúng. Đây là lỗi của phần mềm, không phải do thao tác của bạn: báo bộ phận hỗ trợ kèm mã truy vết.';

/**
 * Hiện lỗi cho người dùng theo `ERROR_POLICY` (rẽ nhánh theo `code`, không theo `detail`). Chỉ truyền văn bản thuần
 * cho `Notifier` (không dựng HTML) và luôn kèm `traceId` khi có. Lỗi có `silent` (request mang `SILENT_ERRORS`) không
 * hiện gì. Giá trị không phải `ApiError` chỉ hiện câu chung: không đưa `message` gốc lên màn hình.
 */
@Injectable({ providedIn: 'root' })
export class ErrorPresenter {
  private readonly notifier = inject(Notifier);
  // Tra cứu lười: chỉ nhánh step-up cần đăng nhập, các lỗi khác (và test của chúng) không kéo AuthService vào.
  private readonly injector = inject(Injector);

  present(error: unknown, options: PresentOptions = {}): void {
    if (!isApiError(error)) {
      this.notifier.error({ title: 'Có lỗi xảy ra', detail: GENERIC_DETAIL });
      return;
    }
    if (error.silent) {
      return;
    }
    const traceId = error.traceId;
    const notice = (title: string, detail: string, actions: NotifyAction[] = []): ErrorNotice => ({
      title,
      detail,
      ...(traceId === undefined ? {} : { traceId }),
      ...(actions.length > 0 ? { actions } : {}),
    });
    const retryAction = (): NotifyAction[] =>
      options.retry === undefined ? [] : [{ label: 'Thử lại', run: options.retry }];

    switch (policyKindFor(error)) {
      case 'conflict-reload':
        this.notifier
          .confirmConflict({ detail: serverDetail(error), ...(traceId === undefined ? {} : { traceId }) })
          .subscribe((answer) => {
            if (answer === 'reload') {
              options.reload?.();
            }
          });
        return;
      case 'relogin':
        this.notifier.info({ title: 'Phiên đăng nhập đã hết hạn', detail: 'Đang chuyển tới trang đăng nhập.' });
        return;
      case 'step-up': {
        const { acrValues, maxAge } = error;
        this.notifier.error(
          notice(
            'Cần xác thực hai lớp',
            'Thao tác này cần xác thực hai lớp. Bấm Xác thực sẽ chuyển sang trang đăng nhập của hệ thống rồi quay lại màn hình này; hãy lưu dữ liệu đang nhập trước, sau đó thực hiện lại thao tác.',
            acrValues === undefined || maxAge === undefined
              ? []
              : [
                  {
                    label: 'Xác thực',
                    run: () => this.injector.get(UnauthorizedCoordinator).stepUp(acrValues, maxAge),
                  },
                ],
          ),
        );
        return;
      }
      case 'forbidden':
        this.notifier.error(notice('Không có quyền', 'Bạn không có quyền thực hiện thao tác này.'));
        return;
      case 'not-found':
        this.notifier.error(
          notice('Không tìm thấy', 'Không tìm thấy dữ liệu. Có thể nó đã bị xóa; hãy làm mới danh sách.'),
        );
        return;
      case 'self-approval':
        this.notifier.error(
          notice('Không được tự duyệt', 'Người lập không được tự duyệt chứng từ: cần người khác duyệt.'),
        );
        return;
      case 'numbering-unavailable':
        this.notifier.error(
          notice(
            'Chưa cấp được số chứng từ',
            'Chưa cấp được số chứng từ, thử lại sau. Nếu còn lặp lại, báo quản trị kèm mã truy vết (thiếu cấu hình đánh số).',
            retryAction(),
          ),
        );
        return;
      case 'document-state-reload':
        this.notifier.error(
          notice(
            'Trạng thái chứng từ đã đổi',
            serverDetail(error),
            options.reload === undefined ? [] : [{ label: 'Tải lại chứng từ', run: options.reload }],
          ),
        );
        return;
      case 'busy-retry':
      case 'retry-same-key':
        this.notifier.error(
          notice(
            error.code === ErrorCodes.NETWORK ? 'Không kết nối được tới hệ thống' : 'Hệ thống đang bận',
            serverDetail(error),
            retryAction(),
          ),
        );
        return;
      case 'programming-error':
        this.notifier.error(notice('Lỗi ứng dụng', PROGRAMMING_DETAIL));
        return;
      case 'field-errors':
        this.notifier.error(notice('Dữ liệu chưa hợp lệ', serverDetail(error)));
        return;
      case 'show-detail':
        this.notifier.error(
          notice(
            error.title !== '' ? error.title : 'Có lỗi xảy ra',
            unknownServerFault(error) ? GENERIC_DETAIL : serverDetail(error),
          ),
        );
        return;
    }
  }
}

/** Mã lạ mà status là 5xx: không tin `detail` (có thể là thông điệp nội bộ của module mới hơn giao diện). */
function unknownServerFault(error: ApiError): boolean {
  return error.status >= 500 && !isKnownErrorCode(error.code);
}

function serverDetail(error: ApiError): string {
  return error.detail !== '' ? error.detail : error.message;
}
