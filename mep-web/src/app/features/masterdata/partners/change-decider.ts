import { DestroyRef, inject, Injectable, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ApiClient, OperationData } from '@api/api-client';
import type { CustomerCreditLimitChangeView, PartnerIdentityChangeView } from '@api/generated';
import { ErrorPresenter } from '@core/errors';
import { IdempotentCommand, withIdempotencyKey } from '@core/http';
import { MfaGate } from '@core/session';
import { Notifier, Question } from '@shared/notify/notifier';
import { filter, Observable, switchMap } from 'rxjs';

export type ChangeKind = 'creditLimit' | 'identity';
export type ChangeDecision = 'approve' | 'reject' | 'cancel';

type ChangeView = CustomerCreditLimitChangeView | PartnerIdentityChangeView;

const LOAD = {
  creditLimit: { url: '/api/customer-credit-limit-changes/{id}' },
  identity: { url: '/api/partner-identity-changes/{id}' },
} as const;

const DECIDE = {
  creditLimit: {
    approve: { url: '/api/customer-credit-limit-changes/{id}/approve' },
    reject: { url: '/api/customer-credit-limit-changes/{id}/reject' },
    cancel: { url: '/api/customer-credit-limit-changes/{id}/cancel' },
  },
  identity: {
    approve: { url: '/api/partner-identity-changes/{id}/approve' },
    reject: { url: '/api/partner-identity-changes/{id}/reject' },
    cancel: { url: '/api/partner-identity-changes/{id}/cancel' },
  },
} as const;

const QUESTIONS: Readonly<Record<ChangeDecision, Question>> = {
  approve: { title: 'Duyệt đề nghị?', acceptLabel: 'Duyệt', comment: { label: 'Ý kiến' } },
  reject: {
    title: 'Từ chối đề nghị?',
    acceptLabel: 'Từ chối',
    danger: true,
    comment: { label: 'Lý do từ chối', required: true, minLength: 10 },
  },
  cancel: { title: 'Hủy đề nghị của bạn?', acceptLabel: 'Hủy đề nghị', danger: true },
};

const DONE: Readonly<Record<ChangeDecision, string>> = {
  approve: 'Đã duyệt đề nghị',
  reject: 'Đã từ chối đề nghị',
  cancel: 'Đã hủy đề nghị',
};

/**
 * Duyệt, từ chối, hủy một đề nghị (tăng hạn mức, đổi tên và mã số thuế). Cấp ở component của thẻ.
 *
 * Danh sách đề nghị không mang phiên bản, nên `ETag` lấy ngay trước lúc gửi. Làm vậy vẫn an toàn vì nội dung đề nghị không sửa
 * được sau khi lập; thứ duy nhất đổi là trạng thái, và lõi từ chối khi đề nghị không còn chờ duyệt.
 */
@Injectable()
export class ChangeDecider {
  private readonly api = inject(ApiClient);
  private readonly notifier = inject(Notifier);
  private readonly presenter = inject(ErrorPresenter);
  private readonly gate = inject(MfaGate);
  private readonly destroyRef = inject(DestroyRef);

  readonly busy = signal(false);

  async decide(kind: ChangeKind, id: string, decision: ChangeDecision, done: () => void): Promise<void> {
    // Lõi đòi hai lớp khi duyệt đổi tên, mã số thuế (ADR 0069) dù mã quyền không nói: hỏi trước khi người dùng viết ý kiến.
    if (kind === 'identity' && decision === 'approve' && !(await this.gate.require())) {
      return;
    }
    this.notifier
      .ask(QUESTIONS[decision])
      .pipe(
        filter((answer) => answer !== null),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe(({ comment }) => {
        const command = new IdempotentCommand((key) => this.send(kind, id, decision, comment, key));
        this.run(command.execute(), () => command.retry(), decision, done);
      });
  }

  private send(
    kind: ChangeKind,
    id: string,
    decision: ChangeDecision,
    note: string | null,
    key: string,
  ): Observable<unknown> {
    return this.api
      .getWithETag<OperationData, { 200: ChangeView }>({ ...LOAD[kind], path: { id } })
      .pipe(
        switchMap(({ etag }) =>
          this.api.post<OperationData, { 200: ChangeView }>(
            { ...DECIDE[kind][decision], path: { id }, ...(decision === 'cancel' ? {} : { body: { note } }) },
            { ifMatch: etag, context: withIdempotencyKey(key) },
          ),
        ),
      );
  }

  private run(
    request: Observable<unknown>,
    again: () => Observable<unknown>,
    decision: ChangeDecision,
    done: () => void,
  ): void {
    this.busy.set(true);
    request.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.busy.set(false);
        this.notifier.info({ title: DONE[decision] });
        done();
      },
      error: (error: unknown) => {
        this.busy.set(false);
        this.presenter.present(error, {
          reload: done,
          retry: () => {
            if (!this.busy()) {
              this.run(again(), again, decision, done);
            }
          },
        });
        // Đề nghị có thể vừa được người khác xử lý: cho danh sách hiện đúng trạng thái mới.
        done();
      },
    });
  }
}
