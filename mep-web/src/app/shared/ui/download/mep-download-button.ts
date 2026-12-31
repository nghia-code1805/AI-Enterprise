import { ChangeDetectionStrategy, Component, DestroyRef, DOCUMENT, inject, input, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import type { DownloadedFile } from '@api/api-client';
import { defer, Observable } from 'rxjs';
import { saveFile } from '@shared/files';

/**
 * Nút tải tệp: `<mep-download-button label="Tải Excel" [load]="exportXlsx" (failed)="presenter.present($event)" />`. `load` thường là
 * `() => api.download(…)`; khóa nút trong lúc tải. Lõi không đặt tên tệp thì dùng `fallbackName`.
 */
@Component({
  selector: 'mep-download-button',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="start()">
      <i class="pi pi-download" aria-hidden="true"></i>
      {{ busy() ? 'Đang tải…' : label() }}
    </button>
  `,
})
export class MepDownloadButton {
  readonly label = input('Tải tệp');
  readonly load = input.required<() => Observable<DownloadedFile>>();
  readonly fallbackName = input('tai-ve');
  readonly failed = output<unknown>();

  protected readonly busy = signal(false);
  private readonly document = inject(DOCUMENT);
  private readonly destroyRef = inject(DestroyRef);

  protected start(): void {
    this.busy.set(true);
    defer(() => this.load()())
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (file) => {
          this.busy.set(false);
          saveFile(this.document, file, this.fallbackName());
        },
        error: (error: unknown) => {
          this.busy.set(false);
          this.failed.emit(error);
        },
        // `load` trả `EMPTY` khi chưa đủ điều kiện để tải (đã báo chỗ thiếu ở form).
        complete: () => this.busy.set(false),
      });
  }
}
