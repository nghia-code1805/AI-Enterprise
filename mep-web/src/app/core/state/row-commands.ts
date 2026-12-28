import { DestroyRef, inject, Injectable, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Observable } from 'rxjs';
import type { ApiError } from '../errors/api-error';
import { ErrorPresenter } from '../errors/error-presenter';
import { IdempotentCommand } from '../http/idempotency';
import { toStoreError } from './store-error';

/**
 * Lệnh ghi của một thẻ có danh sách con (quy đổi, mã vạch, tỷ giá): thêm dòng, ngừng dùng dòng. Cấp ở component của thẻ.
 *
 * Dòng của danh sách không mang phiên bản, nên khi đổi trạng thái thì `ETag` lấy ngay trước lúc gửi. Làm vậy vẫn an toàn vì nội dung
 * các dòng này không sửa được sau khi thêm; thứ duy nhất đổi là trạng thái.
 */
@Injectable()
export class RowCommands {
  private readonly presenter = inject(ErrorPresenter);
  private readonly destroyRef = inject(DestroyRef);

  readonly busy = signal(false);
  /** Lỗi của lần thêm gần nhất, để đưa vào ô của form. Lỗi của lần sửa chỉ hiện thông báo. */
  readonly error = signal<ApiError | null>(null);

  /**
   * Thêm: một `Idempotency-Key` cho mỗi lần bấm, bấm "Thử lại" thì giữ khóa cũ. `shownHere` là các mã lỗi mà màn hình tự giải thích
   * bên cạnh form, nên không hiện thêm thông báo.
   */
  add<T>(send: (key: string) => Observable<T>, done: (added: T) => void, shownHere: readonly string[] = []): void {
    const command = new IdempotentCommand(send);
    this.run(
      command.execute(),
      () => command.retry(),
      done,
      (error) => this.error.set(error),
      shownHere,
    );
  }

  /** Sửa: `send` lấy `ETag` rồi gửi, nên gửi lại là chạy lại từ đầu. */
  change(send: () => Observable<unknown>, done: () => void): void {
    this.run(send(), send, done);
  }

  private run<T>(
    request: Observable<T>,
    again: () => Observable<T>,
    done: (result: T) => void,
    failed: (error: ApiError) => void = () => undefined,
    shownHere: readonly string[] = [],
  ): void {
    this.busy.set(true);
    this.error.set(null);
    request.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (result) => {
        this.busy.set(false);
        done(result);
      },
      error: (failure: unknown) => {
        this.busy.set(false);
        const error = toStoreError(failure);
        failed(error);
        if (shownHere.includes(error.code)) {
          return;
        }
        this.presenter.present(error, {
          retry: () => {
            if (!this.busy()) {
              this.run(again(), again, done, failed, shownHere);
            }
          },
        });
      },
    });
  }
}
