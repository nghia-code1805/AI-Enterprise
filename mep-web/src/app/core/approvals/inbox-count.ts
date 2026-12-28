import { HttpContext } from '@angular/common/http';
import { computed, DestroyRef, effect, inject, Injectable, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ApiClient, OperationData } from '@api/api-client';
import type { ApprovalInboxCount } from '@api/generated';
import { catchError, debounceTime, EMPTY, of, Subject, switchMap } from 'rxjs';
import { SILENT_ERRORS, SKIP_RETRY } from '../http/http-context';
import { SessionStore } from '../session/session.store';
import { UpdatesService } from '../updates/updates.service';

/** Nhiều việc xong liền nhau thì chỉ hỏi lại một lần. */
const SETTLE_MS = 300;

/**
 * Số việc chờ người đang đăng nhập duyệt, cho con số ở menu. Hỏi lại khi change feed báo có gì đổi (tối đa một lần mỗi nhịp 15 giây)
 * và ngay sau khi chính người này duyệt hay trả về. Người không giữ quyền duyệt nào thì không hỏi. Lỗi thì giữ số cũ, không báo:
 * thiếu con số này không chặn việc gì.
 */
@Injectable({ providedIn: 'root' })
export class InboxCount {
  private readonly api = inject(ApiClient);
  private readonly session = inject(SessionStore);
  private readonly state = signal<ApprovalInboxCount | null>(null);
  private readonly requests = new Subject<boolean>();
  private readonly context = new HttpContext().set(SKIP_RETRY, true).set(SILENT_ERRORS, true);

  /** Người này có giữ quyền duyệt nào không. */
  readonly isApprover = computed(
    () =>
      this.session.status() === 'ready' && [...this.session.permissions()].some((code) => code.endsWith(':approve')),
  );
  /** `null` khi không có việc nào hoặc chưa biết; còn việc chưa xét tới thì có dấu cộng. */
  readonly text = computed(() => {
    const state = this.state();
    return state === null || (state.count === 0 && !state.more)
      ? null
      : `${String(state.count)}${state.more ? '+' : ''}`;
  });

  constructor() {
    this.requests
      .pipe(
        debounceTime(SETTLE_MS),
        switchMap((active) =>
          active
            ? this.api
                .get<OperationData, { 200: ApprovalInboxCount }>(
                  { url: '/api/approvals/inbox/count' },
                  { context: this.context },
                )
                .pipe(catchError(() => EMPTY))
            : of(null),
        ),
        takeUntilDestroyed(),
      )
      .subscribe((count) => this.state.set(count));
    effect(() => {
      this.isApprover();
      untracked(() => this.refresh());
    });
    inject(DestroyRef).onDestroy(inject(UpdatesService).watchAny(() => this.refresh()));
  }

  refresh(): void {
    this.requests.next(this.isApprover());
  }
}
