import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  inject,
  input,
  untracked,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { CustomerView } from '@api/generated';
import { applyFieldErrors } from '@core/errors';
import { UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { compare } from '@shared/decimal/decimal';
import { formatVnd } from '@shared/format';
import { decimalRange, textOrNull, trimmedLength } from '@shared/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepDecimalInput, MepField, MepTextInput } from '@ui';
import { ChangeDecider } from '../partners/change-decider';
import { ChangeList, ChangeRow } from '../partners/change-list';
import { CreditLimitChangesStore } from '../partners/changes.store';
import { CustomerStore } from './customer.store';

/**
 * Thẻ hạn mức công nợ (ADR 0050): giảm hoặc giữ thì có hiệu lực ngay; tăng thì thành đề nghị chờ người khác duyệt, lý do bắt buộc.
 * Form nói rõ trường hợp nào ngay khi người dùng gõ số, không đợi lõi trả lời.
 */
@Component({
  selector: 'mep-customer-credit-tab',
  imports: [ReactiveFormsModule, ChangeList, MepDecimalInput, MepField, MepTextInput],
  providers: [ChangeDecider, CreditLimitChangesStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <dl class="mep-facts">
      <div>
        <dt>Hạn mức hiện tại</dt>
        <dd data-testid="credit-limit">{{ current() }} đ</dd>
      </div>
    </dl>
    @if (settable()) {
      <form [formGroup]="form" novalidate (ngSubmit)="submit()">
        <div class="mep-form-grid">
          <mep-field label="Hạn mức mới (VND)" required [control]="form.controls.creditLimit">
            <mep-decimal-input formControlName="creditLimit" kind="money" />
          </mep-field>
          @if (raising()) {
            <mep-field
              class="mep-form-wide"
              label="Lý do tăng hạn mức"
              required
              hint="Từ 10 đến 500 ký tự. Tăng hạn mức cần người khác duyệt mới có hiệu lực."
              [control]="form.controls.reason"
            >
              <mep-text-input formControlName="reason" [maxLength]="500" [rows]="2" />
            </mep-field>
          }
        </div>
        <div class="mep-form-actions">
          <button type="submit" class="mep-button" [disabled]="!store.idle()">
            {{ raising() ? 'Gửi đề nghị tăng' : 'Đặt hạn mức' }}
          </button>
        </div>
      </form>
    }
    <h2>Đề nghị tăng hạn mức</h2>
    <mep-change-list
      [changes]="rows()"
      [loading]="changes.loading()"
      [error]="changes.error()?.detail ?? null"
      [busy]="decider.busy()"
      [canApprove]="canApprove()"
      [canRequest]="canUpdate()"
      (decide)="decider.decide('creditLimit', $event.id, $event.decision, refresh)"
      (retry)="changes.reload()"
    />
  `,
})
export class CustomerCreditTab {
  readonly customer = input.required<CustomerView>();

  protected readonly store = inject(CustomerStore);
  protected readonly changes = inject(CreditLimitChangesStore);
  protected readonly decider = inject(ChangeDecider);
  private readonly session = inject(SessionStore);
  private readonly notifier = inject(Notifier);

  protected readonly form = new FormGroup({
    creditLimit: new FormControl<string | null>(null, [Validators.required, decimalRange('0', '9999999999999999999')]),
    reason: new FormControl<string | null>(null, trimmedLength(10, 500)),
  });
  private readonly typed = toSignal(this.form.controls.creditLimit.valueChanges, { initialValue: null });

  protected readonly canUpdate = computed(() => this.session.can('masterdata.customer-credit-limit:update'));
  protected readonly canApprove = computed(() => this.session.can('masterdata.customer-credit-limit:approve'));
  protected readonly settable = computed(
    () => this.canUpdate() && (this.customer().status === 'DRAFT' || this.customer().status === 'ACTIVE'),
  );
  protected readonly current = computed(() => formatVnd(this.customer().creditLimit));
  protected readonly raising = computed(() => {
    const typed = this.typed();
    return typed !== null && compare(typed, this.customer().creditLimit) > 0;
  });
  protected readonly rows = computed(() =>
    this.changes.items().map((change): ChangeRow => ({
      ...change,
      facts: [
        {
          label: 'Hạn mức',
          before: `${formatVnd(change.previousLimit)} đ`,
          after: `${formatVnd(change.requestedLimit)} đ`,
        },
      ],
    })),
  );
  /** Sau khi một đề nghị được xử lý: hạn mức của khách hàng có thể đã đổi. */
  protected readonly refresh = (): void => {
    this.changes.reload();
    this.store.reload();
  };

  constructor() {
    inject(UnsavedChanges).track(() => this.form.dirty, inject(DestroyRef));
    const customerId = computed(() => this.customer().id);
    effect(() => {
      const id = customerId();
      untracked(() => this.changes.load({ filter: { customerId: id } }));
    });
    // Không tăng thì không hỏi lý do, và ô đang ẩn không được chặn việc lưu.
    effect(() => {
      const reason = this.form.controls.reason;
      if (this.raising()) {
        reason.enable({ emitEvent: false });
      } else {
        reason.disable({ emitEvent: false });
      }
    });
    effect(() => {
      const error = this.store.error();
      if (error !== null) {
        untracked(() => applyFieldErrors(this.form, error));
      }
    });
  }

  protected submit(): void {
    this.form.markAllAsTouched();
    const { creditLimit, reason } = this.form.getRawValue();
    if (this.form.invalid || creditLimit === null || !this.store.idle()) {
      return;
    }
    const body = { creditLimit, reason: this.raising() ? textOrNull(reason) : null };
    this.store.save({ kind: 'creditLimit', body }, ({ status }) => {
      this.form.reset();
      this.notifier.info(
        status === 202
          ? { title: 'Đã gửi đề nghị tăng hạn mức', detail: 'Hạn mức chưa đổi cho tới khi một người khác duyệt.' }
          : { title: 'Đã đặt hạn mức mới' },
      );
      this.changes.reload();
    });
  }
}
