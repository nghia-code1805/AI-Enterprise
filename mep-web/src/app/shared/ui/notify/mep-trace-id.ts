import { ChangeDetectionStrategy, Component, computed, input, linkedSignal } from '@angular/core';
import { Button } from 'primeng/button';

type CopyState = 'idle' | 'copied' | 'failed';

/**
 * Mã truy vết của một lỗi kèm nút "Chép mã" (nội bộ của `mep-ui`, dùng trong toast và hộp thoại). Mã hiện thành văn
 * bản chọn được để người dùng chép tay khi trình duyệt không cho ghi clipboard (trang không an toàn, thiếu quyền,
 * trình duyệt cũ); kết quả chép báo bằng vùng `aria-live`.
 */
@Component({
  selector: 'mep-trace-id',
  imports: [Button],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (traceId(); as id) {
      <div class="mep-trace-id">
        <span
          >Mã truy vết: <code>{{ id }}</code></span
        >
        <p-button label="Chép mã" size="small" severity="secondary" [text]="true" (onClick)="copy(id)" />
        <span class="mep-trace-id-status" data-testid="copy-status" aria-live="polite">{{ statusText() }}</span>
      </div>
    }
  `,
  styles: `
    .mep-trace-id {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.25rem 0.5rem;
      margin-top: 0.5rem;
      font-size: 0.875rem;
    }
    code {
      user-select: all;
      overflow-wrap: anywhere;
    }
  `,
})
export class MepTraceId {
  readonly traceId = input<string | undefined>();

  /** Về `idle` mỗi khi mã đổi: trạng thái "Đã chép" của mã cũ không được dính sang mã mới. */
  private readonly state = linkedSignal<string | undefined, CopyState>({
    source: this.traceId,
    computation: () => 'idle',
  });

  protected readonly statusText = computed(() => {
    switch (this.state()) {
      case 'copied':
        return 'Đã chép';
      case 'failed':
        return 'Chưa chép được, hãy chọn mã và sao chép thủ công';
      default:
        return '';
    }
  });

  protected async copy(traceId: string): Promise<void> {
    try {
      // Thiếu API (trang http thường, trình duyệt cũ) hay bị từ chối quyền đều rơi về cách chép thủ công.
      const clipboard = typeof navigator === 'undefined' ? undefined : navigator.clipboard;
      if (clipboard === undefined) {
        this.state.set('failed');
        return;
      }
      await clipboard.writeText(traceId);
      this.state.set('copied');
    } catch {
      this.state.set('failed');
    }
  }
}
