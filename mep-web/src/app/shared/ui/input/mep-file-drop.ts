import { ChangeDetectionStrategy, Component, input, output, signal } from '@angular/core';

/**
 * Ô chọn một tệp: bấm để chọn hoặc kéo thả vào. `<mep-file-drop accept=".xlsx,.csv" hint="Tối đa 10 MB" [busy]="uploading()"
 * (picked)="send($event)" />`. Không kiểm loại hay cỡ tệp (kéo thả bỏ qua được `accept`): nơi nhận tự kiểm. Chọn lại đúng tệp vừa
 * chọn vẫn phát, để nạp lại sau khi sửa tệp.
 */
@Component({
  selector: 'mep-file-drop',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <label
      class="mep-file-drop"
      [class.mep-file-over]="over()"
      [class.mep-file-busy]="busy()"
      (dragover)="onDragOver($event)"
      (dragleave)="over.set(false)"
      (drop)="onDrop($event)"
    >
      <input
        type="file"
        class="mep-visually-hidden"
        [accept]="accept()"
        [disabled]="busy()"
        (change)="onChange($event)"
      />
      <i class="pi pi-upload" aria-hidden="true"></i>
      <span role="status">{{ busy() ? busyLabel() : 'Kéo tệp vào đây hoặc bấm để chọn' }}</span>
      @if (hint(); as text) {
        <small>{{ text }}</small>
      }
    </label>
    @if (tooMany()) {
      <p class="mep-note" role="alert">Mỗi lần chỉ nạp được một tệp.</p>
    }
  `,
  styles: `
    .mep-file-drop {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: 0.5rem;
      max-width: 40rem;
      padding: 2rem 1rem;
      border: 2px dashed var(--p-content-border-color, #cbd5e1);
      border-radius: var(--p-content-border-radius, 6px);
      text-align: center;
      cursor: pointer;
    }
    .mep-file-drop:hover,
    .mep-file-over {
      border-color: var(--p-primary-color, #1d4ed8);
      background: var(--p-content-hover-background, #f1f5f9);
    }
    .mep-file-drop:focus-within {
      outline: 2px solid var(--p-primary-color, #1d4ed8);
      outline-offset: 2px;
    }
    .mep-file-busy {
      cursor: progress;
      opacity: 0.7;
    }
    small {
      color: var(--p-text-muted-color, #64748b);
    }
  `,
})
export class MepFileDrop {
  /** Đuôi tệp cho hộp chọn tệp: `.xlsx,.csv`. */
  readonly accept = input('');
  readonly hint = input<string>();
  /** Đang xử lý tệp vừa chọn: không nhận tệp mới. */
  readonly busy = input(false);
  readonly busyLabel = input('Đang tải lên…');
  readonly picked = output<File>();

  protected readonly over = signal(false);
  protected readonly tooMany = signal(false);

  protected onDragOver(event: DragEvent): void {
    event.preventDefault();
    this.over.set(!this.busy());
  }

  protected onDrop(event: DragEvent): void {
    // Không chặn thì trình duyệt rời trang để mở tệp.
    event.preventDefault();
    this.over.set(false);
    this.pick(event.dataTransfer?.files);
  }

  protected onChange(event: Event): void {
    const field = event.target as HTMLInputElement;
    this.pick(field.files);
    field.value = '';
  }

  private pick(files: FileList | null | undefined): void {
    const [file, ...others] = Array.from(files ?? []);
    if (file === undefined || this.busy()) {
      return;
    }
    this.tooMany.set(others.length > 0);
    if (others.length === 0) {
      this.picked.emit(file);
    }
  }
}
