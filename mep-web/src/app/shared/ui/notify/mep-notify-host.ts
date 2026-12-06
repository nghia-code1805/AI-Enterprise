import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { ToastMessageOptions } from 'primeng/api';
import { Button } from 'primeng/button';
import { ConfirmDialog } from 'primeng/confirmdialog';
import { Toast } from 'primeng/toast';
import { Notifier, type NotifyAction } from '@shared/notify/notifier';
import { ConflictConfirmation, MepNotifier, MepToastData } from './mep-notifier';
import { MepTraceId } from './mep-trace-id';

/**
 * Nơi hiện toast và hộp thoại xác nhận của `MepNotifier`. **Đặt đúng một lần** ở gốc `App` (`app.html`):
 * `<mep-notify-host />`. Đặt hai lần thì mỗi thông báo hiện hai lần; không đặt thì `Notifier` gọi mà không hiện gì.
 *
 * Mọi nội dung máy chủ đi vào đây (tiêu đề, `detail`, `traceId`) được hiện bằng nội suy `{{ }}` của Angular (văn bản
 * thuần, không `innerHTML`): `p-toast` tự dùng nội suy cho `summary` và `detail`; hộp thoại xác nhận của PrimeNG mặc
 * định dựng `message` bằng `[innerHTML]` nên ở đây thay bằng mẫu `#message`.
 */
@Component({
  selector: 'mep-notify-host',
  imports: [Toast, ConfirmDialog, Button, MepTraceId],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <p-toast position="top-right" (onClose)="closed($event.message)">
      <ng-template #message let-message let-closeFn="closeFn">
        <!-- Biểu tượng và nhãn ẩn theo mức độ: không chỉ phân biệt lỗi/cảnh báo/thông tin bằng màu (WCAG 1.4.1). -->
        <i class="pi mep-toast-icon" [class]="iconOf(message.severity)" aria-hidden="true"></i>
        <div class="mep-toast">
          <div class="p-toast-summary">
            <span class="mep-visually-hidden">{{ labelOf(message.severity) }}</span> {{ message.summary }}
          </div>
          @if (message.detail) {
            <div class="p-toast-detail">{{ message.detail }}</div>
          }
          <mep-trace-id [traceId]="dataOf(message).traceId" />
          @if (dataOf(message).actions.length > 0) {
            <div class="mep-toast-actions">
              @for (action of dataOf(message).actions; track $index) {
                <p-button
                  [label]="action.label"
                  size="small"
                  severity="secondary"
                  (onClick)="run(action, closeFn, $event)"
                />
              }
            </div>
          }
        </div>
      </ng-template>
    </p-toast>
    <p-confirmdialog>
      <ng-template #message let-confirmation>
        <div class="mep-confirm">
          <span class="mep-confirm-text">{{ confirmation.message }}</span>
          <mep-trace-id [traceId]="traceIdOf(confirmation)" />
        </div>
      </ng-template>
    </p-confirmdialog>
  `,
  styles: `
    .mep-toast {
      flex: 1;
      min-width: 0;
    }
    .mep-toast-icon {
      flex: none;
      font-size: 1.25rem;
      margin-top: 0.125rem;
    }
    .mep-visually-hidden {
      position: absolute;
      width: 1px;
      height: 1px;
      margin: -1px;
      padding: 0;
      overflow: hidden;
      clip-path: inset(50%);
      white-space: nowrap;
      border: 0;
    }
    .mep-toast-actions {
      display: flex;
      gap: 0.5rem;
      margin-top: 0.5rem;
    }
    .mep-confirm-text {
      white-space: pre-line;
      overflow-wrap: anywhere;
    }
  `,
})
export class MepNotifyHost {
  private readonly notifier = inject(Notifier);

  /** Lớp biểu tượng `pi` theo mức độ của toast. */
  protected iconOf(severity: string | undefined): string {
    switch (severity) {
      case 'error':
        return 'pi-times-circle';
      case 'warn':
        return 'pi-exclamation-triangle';
      case 'success':
        return 'pi-check-circle';
      default:
        return 'pi-info-circle';
    }
  }

  /** Nhãn chỉ dành cho trình đọc màn hình, đứng trước tiêu đề. */
  protected labelOf(severity: string | undefined): string {
    switch (severity) {
      case 'error':
        return 'Lỗi:';
      case 'warn':
        return 'Cảnh báo:';
      case 'success':
        return 'Thành công:';
      default:
        return 'Thông tin:';
    }
  }

  protected closed(message: ToastMessageOptions): void {
    if (this.notifier instanceof MepNotifier) {
      this.notifier.toastClosed(message);
    }
  }

  /** `data` của toast do `MepNotifier` đặt; toast từ nơi khác (không có `data`) được đọc như không có mã, không có nút. */
  protected dataOf(message: { data?: Partial<MepToastData> | null }): MepToastData {
    const data = message.data;
    return {
      ...(typeof data?.traceId === 'string' ? { traceId: data.traceId } : {}),
      actions: Array.isArray(data?.actions) ? data.actions : [],
    };
  }

  protected traceIdOf(confirmation: ConflictConfirmation | null | undefined): string | undefined {
    return typeof confirmation?.traceId === 'string' ? confirmation.traceId : undefined;
  }

  /** Chạy hành động rồi đóng toast (hành động như "Thử lại" xong thì thông báo cũ hết ý nghĩa). */
  protected run(action: NotifyAction, close: (event: Event) => void, event: Event): void {
    action.run();
    close(event);
  }
}
