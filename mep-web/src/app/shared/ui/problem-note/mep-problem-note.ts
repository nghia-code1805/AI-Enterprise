import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import type { ApiError } from '@api/api-error';

/** Lý do lõi từ chối thao tác vừa rồi, kèm từng dòng của `errors[]`; dòng đã hiện ở đúng ô của form thì bỏ qua. */
@Component({
  selector: 'mep-problem-note',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (error(); as error) {
      <div class="mep-note" role="alert">
        {{ error.detail }}
        @if (reasons().length > 0) {
          <ul>
            @for (reason of reasons(); track $index) {
              <li>{{ reason }}</li>
            }
          </ul>
        }
      </div>
    }
  `,
})
export class MepProblemNote {
  readonly error = input.required<ApiError | null>();
  /** Tên các ô đang hiện trên form. */
  readonly shownFields = input<readonly string[]>([]);

  protected readonly reasons = computed(() =>
    (this.error()?.errors ?? [])
      .filter(({ field }) => !this.shownFields().includes(field))
      .map(({ message }) => message),
  );
}
