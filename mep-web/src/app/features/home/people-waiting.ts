import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { ApiClient, OperationData } from '@api/api-client';
import type { PageResultUserSummary } from '@api/generated';

/** Nhắc quản trị: bao nhiêu người đã có tài khoản mà chưa được giao vai trò. Không đếm được thì không hiện gì, trang chủ không hỏng vì nó. */
@Component({
  selector: 'mep-people-waiting',
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (count() > 0) {
      <p class="mep-note" data-testid="people-waiting">
        <a routerLink="/platform/users" [queryParams]="waiting">Có {{ count() }} người chưa có vai trò</a>, nên chưa làm
        được việc gì.
      </p>
    }
  `,
})
export class PeopleWaiting {
  protected readonly waiting = { status: 'ACTIVE', withoutRole: 'true' };
  private readonly page = signal<PageResultUserSummary | null>(null);
  protected readonly count = computed(() => this.page()?.totalItems ?? 0);

  constructor() {
    inject(ApiClient)
      .get<OperationData, { 200: PageResultUserSummary }>({
        url: '/api/users',
        query: { ...this.waiting, page: 0, size: 1 },
      })
      .pipe(takeUntilDestroyed())
      .subscribe({
        next: (page) => {
          this.page.set(page);
        },
        error: () => undefined,
      });
  }
}
