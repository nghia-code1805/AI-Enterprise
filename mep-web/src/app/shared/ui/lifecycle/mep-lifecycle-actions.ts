import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { DocumentStatus, isDocumentStatus } from '@shared/document';
import { Button } from 'primeng/button';
import type { ButtonSeverity } from 'primeng/types/button';

/** Hành động trên vòng đời chứng từ. `submit` là "gửi duyệt" (sự kiện tương ứng tên `submitForApproval`). */
export type MepLifecycleAction = 'edit' | 'submit' | 'approve' | 'returnToDraft' | 'delete' | 'reverse';

/** Quyền của người dùng với từng hành động (theo `can` mà màn hình tính từ quyền và chứng từ). Thiếu khóa là không có quyền. */
export type MepLifecycleCan = Partial<Record<MepLifecycleAction, boolean>>;

/**
 * Hành động hợp lệ theo trạng thái (vòng đời Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ). Chứng từ đã duyệt hoặc đã ghi
 * sổ không bao giờ có Sửa hoặc Xóa: chỉ lập chứng từ đảo.
 */
const ACTIONS_BY_STATUS: Readonly<Record<DocumentStatus, readonly MepLifecycleAction[]>> = {
  DRAFT: ['edit', 'submit', 'delete'],
  PENDING_APPROVAL: ['approve', 'returnToDraft'],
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
  returnToDraft: { label: 'Trả về Nháp', icon: 'pi pi-undo', severity: 'secondary', outlined: true },
  delete: { label: 'Xóa', icon: 'pi pi-trash', severity: 'danger', outlined: true },
  reverse: { label: 'Lập chứng từ đảo', icon: 'pi pi-replay', severity: 'warn', outlined: false },
};

/**
 * Thanh thao tác của một chứng từ theo trạng thái: `<mep-lifecycle-actions [status] [can] [isCreator] [busy] />`.
 * Chỉ hiện nút khi trạng thái cho phép **và** `can[hành động]` là `true`; chỉ giao diện, lõi vẫn là chốt cuối (quyền
 * và `MEP-PLT-SELF-APPROVAL`).
 *
 * - Người lập không được tự duyệt: khi `isCreator`, nút "Duyệt" **không có**, và nếu người dùng vốn có quyền duyệt thì
 *   hiện dòng chữ "Người lập không được tự duyệt" ngay cạnh các nút còn lại. Chọn dòng chữ hiện sẵn thay cho tooltip
 *   trên nút vô hiệu: nút bị `disabled` không nhận focus hay hover nên tooltip không tới được bàn phím và màn hình cảm
 *   ứng.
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
    @if (visible().length > 0 || selfApprovalHint()) {
      <div class="mep-lifecycle" role="group" aria-label="Thao tác với chứng từ" [attr.aria-busy]="busy()">
        @for (item of visible(); track item.action) {
          <p-button
            [label]="item.view.label"
            [icon]="item.view.icon"
            [severity]="item.view.severity"
            [outlined]="item.view.outlined"
            [disabled]="busy()"
            (onClick)="fire(item.action)"
          />
        }
        @if (selfApprovalHint()) {
          <span class="mep-lifecycle-hint" role="note">Người lập không được tự duyệt</span>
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
    .mep-lifecycle-hint {
      color: var(--p-text-muted-color, #64748b);
      font-size: 0.875rem;
    }
  `,
})
export class MepLifecycleActions {
  /** Trạng thái chứng từ (`DocumentStatus`); giá trị lạ không hiện nút nào. */
  readonly status = input<string | null | undefined>();
  readonly can = input<MepLifecycleCan>({});
  /** Người dùng hiện tại là người lập chứng từ. */
  readonly isCreator = input(false);
  /** Đang gửi lệnh: khóa mọi nút. */
  readonly busy = input(false);

  readonly edit = output();
  readonly submitForApproval = output();
  readonly approve = output();
  readonly returnToDraft = output();
  readonly delete = output();
  readonly reverse = output();

  private readonly allowed = computed<readonly MepLifecycleAction[]>(() => {
    const status = this.status();
    return isDocumentStatus(status) ? ACTIONS_BY_STATUS[status] : [];
  });

  protected readonly visible = computed(() => {
    const can = this.can();
    const creator = this.isCreator();
    return this.allowed()
      .filter((action) => can[action] === true && !(action === 'approve' && creator))
      .map((action) => ({ action, view: VIEWS[action] }));
  });

  /** Người dùng có quyền duyệt chứng từ đang chờ nhưng là người lập: nói rõ vì sao không có nút Duyệt. */
  protected readonly selfApprovalHint = computed(
    () => this.allowed().includes('approve') && this.can().approve === true && this.isCreator(),
  );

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
