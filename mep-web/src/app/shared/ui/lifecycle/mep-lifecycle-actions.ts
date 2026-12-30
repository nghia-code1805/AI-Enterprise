import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { DocumentStatus, isDocumentStatus } from '@shared/document';
import { Button } from 'primeng/button';
import type { ButtonSeverity } from 'primeng/types/button';

/** Hành động trên vòng đời chứng từ. `submit` là "gửi duyệt" (sự kiện tương ứng tên `submitForApproval`). */
export type MepLifecycleAction =
  'edit' | 'submit' | 'approve' | 'approveByException' | 'returnToDraft' | 'delete' | 'reverse';

/** Quyền của người dùng với từng hành động (theo `can` mà màn hình tính từ quyền và chứng từ). Thiếu khóa là không có quyền. */
export type MepLifecycleCan = Partial<Record<MepLifecycleAction, boolean>>;

/**
 * Hành động hợp lệ theo trạng thái (vòng đời Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ). Chứng từ đã duyệt hoặc đã ghi
 * sổ không bao giờ có Sửa hoặc Xóa: chỉ lập chứng từ đảo.
 */
const ACTIONS_BY_STATUS: Readonly<Record<DocumentStatus, readonly MepLifecycleAction[]>> = {
  DRAFT: ['edit', 'submit', 'delete'],
  PENDING_APPROVAL: ['approve', 'approveByException', 'returnToDraft'],
  APPROVED: ['reverse'],
  POSTED: ['reverse'],
};

interface ActionView {
  label: string;
  icon: string;
  severity: ButtonSeverity;
  outlined: boolean;
}

const VIEWS: Readonly<Record<MepLifecycleAction, ActionView>> = {
  edit: { label: 'Sửa', icon: 'pi pi-pencil', severity: 'secondary', outlined: true },
  submit: { label: 'Gửi duyệt', icon: 'pi pi-send', severity: null, outlined: false },
  approve: { label: 'Duyệt', icon: 'pi pi-check', severity: 'success', outlined: false },
  approveByException: {
    label: 'Duyệt bằng ngoại lệ',
    icon: 'pi pi-exclamation-triangle',
    severity: 'warn',
    outlined: true,
  },
  returnToDraft: { label: 'Trả về Nháp', icon: 'pi pi-undo', severity: 'secondary', outlined: true },
  delete: { label: 'Xóa', icon: 'pi pi-trash', severity: 'danger', outlined: true },
  reverse: { label: 'Lập chứng từ đảo', icon: 'pi pi-replay', severity: 'warn', outlined: false },
};

/**
 * Thanh thao tác của một chứng từ theo trạng thái: `<mep-lifecycle-actions [status] [can] [busy] />`.
 * Chỉ hiện nút khi trạng thái cho phép **và** `can[hành động]` là `true`; chỉ giao diện, lõi vẫn là chốt cuối (quyền
 * và `MEP-PLT-SELF-APPROVAL`).
 *
 * - Ai duyệt được là do lõi trả lời (`DocumentApproval.canApprove`); vì sao không duyệt được thì `mep-approval-note` nói.
 * - `busy` khóa mọi nút (đang gửi lệnh); bấm không phát sự kiện.
 * - Trạng thái lạ, `null`, `undefined` không hiện nút nào.
 *
 * Sự kiện cùng tên hành động; riêng "gửi duyệt" là `submitForApproval` vì `submit` trùng sự kiện DOM của biểu mẫu
 * (nổi bọt lên và làm `(submit)` chạy hai lần khi đặt trong `<form>`; luật `no-output-native` cũng chặn).
 */
@Component({
  selector: 'mep-lifecycle-actions',
  imports: [Button],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (visible().length > 0) {
      <div class="mep-lifecycle" role="group" aria-label="Thao tác với chứng từ" [attr.aria-busy]="busy()">
        @for (item of visible(); track item.action) {
          <p-button
            [label]="item.view.label"
            [ariaLabel]="item.view.label"
            [icon]="item.view.icon"
            [severity]="item.view.severity"
            [outlined]="item.view.outlined"
            [disabled]="busy()"
            (onClick)="fire(item.action)"
          />
        }
      </div>
    }
  `,
  styles: `
    .mep-lifecycle {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.5rem;
    }
  `,
})
export class MepLifecycleActions {
  /** Trạng thái chứng từ (`DocumentStatus`); giá trị lạ không hiện nút nào. */
  readonly status = input<string | null | undefined>();
  readonly can = input<MepLifecycleCan>({});
  /** Đang gửi lệnh: khóa mọi nút. */
  readonly busy = input(false);
  /** Chữ riêng của loại chứng từ cho một vài nút: phiếu kho thì "Xác nhận" thay cho "Duyệt". */
  readonly labels = input<Partial<Record<MepLifecycleAction, string>>>({});

  readonly edit = output();
  readonly submitForApproval = output();
  readonly approve = output();
  readonly approveByException = output();
  readonly returnToDraft = output();
  readonly delete = output();
  readonly reverse = output();

  private readonly allowed = computed<readonly MepLifecycleAction[]>(() => {
    const status = this.status();
    return isDocumentStatus(status) ? ACTIONS_BY_STATUS[status] : [];
  });

  protected readonly visible = computed(() => {
    const can = this.can();
    const labels = this.labels();
    return this.allowed()
      .filter((action) => can[action] === true)
      .map((action) => ({ action, view: { ...VIEWS[action], label: labels[action] ?? VIEWS[action].label } }));
  });

  protected fire(action: MepLifecycleAction): void {
    if (this.busy() || !this.visible().some((item) => item.action === action)) {
      return;
    }
    switch (action) {
      case 'edit':
        this.edit.emit();
        break;
      case 'submit':
        this.submitForApproval.emit();
        break;
      case 'approve':
        this.approve.emit();
        break;
      case 'approveByException':
        this.approveByException.emit();
        break;
      case 'returnToDraft':
        this.returnToDraft.emit();
        break;
      case 'delete':
        this.delete.emit();
        break;
      case 'reverse':
        this.reverse.emit();
        break;
    }
  }
}
