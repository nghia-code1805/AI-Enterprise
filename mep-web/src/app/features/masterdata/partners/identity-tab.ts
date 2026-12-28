import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { ApiClient, OperationData } from '@api/api-client';
import type { PartnerIdentityChangeRequest, PartnerIdentityChangeView, PartnerKind } from '@api/generated';
import { applyFieldErrors, ErrorPresenter, isApiError } from '@core/errors';
import { UnsavedChanges } from '@core/forms';
import { IdempotentCommand, withIdempotencyKey } from '@core/http';
import { SessionStore } from '@core/session';
import { textOrNull, trimmedLength } from '@shared/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepField, MepTextInput } from '@ui';
import type { Observable } from 'rxjs';
import { ChangeDecider } from './change-decider';
import { ChangeList, ChangeRow } from './change-list';
import { IdentityChangesStore } from './changes.store';
import { TAX_CODE_HINT, TAX_CODE_PATTERN } from '../common/codes';
import { PARTNER, PartnerView } from './partner';

const NONE = '(không có)';

const REQUEST = {
  CUSTOMER: { url: '/api/customers/{id}/identity-changes' },
  SUPPLIER: { url: '/api/suppliers/{id}/identity-changes' },
} as const satisfies Record<PartnerKind, unknown>;

/** Thẻ đổi tên, mã số thuế của đối tác đã duyệt (ADR 0069): lập đề nghị kèm lý do, người khác duyệt thì mới đổi. */
@Component({
  selector: 'mep-partner-identity-tab',
  imports: [ReactiveFormsModule, ChangeList, MepField, MepTextInput],
  providers: [ChangeDecider, IdentityChangesStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (canUpdate() && !pending()) {
      <form [formGroup]="form" novalidate (ngSubmit)="submit()">
        <div class="mep-form-grid">
          <mep-field label="Tên mới" required [control]="form.controls.name">
            <mep-text-input formControlName="name" [maxLength]="200" />
          </mep-field>
          <mep-field label="Mã số thuế mới" [hint]="taxHint" [control]="form.controls.taxCode">
            <mep-text-input formControlName="taxCode" [maxLength]="20" />
          </mep-field>
          <mep-field
            class="mep-form-wide"
            label="Lý do"
            required
            hint="Từ 10 đến 500 ký tự."
            [control]="form.controls.reason"
          >
            <mep-text-input formControlName="reason" [maxLength]="500" [rows]="2" />
          </mep-field>
        </div>
        <div class="mep-form-actions">
          <button type="submit" class="mep-button" [disabled]="sending()">
            {{ sending() ? 'Đang gửi…' : 'Gửi đề nghị' }}
          </button>
        </div>
      </form>
    }
    <h2>Các đề nghị</h2>
    <mep-change-list
      [changes]="rows()"
      [loading]="changes.loading()"
      [error]="changes.error()?.detail ?? null"
      [busy]="decider.busy()"
      [canApprove]="canApprove()"
      [canRequest]="canUpdate()"
      (decide)="decider.decide('identity', $event.id, $event.decision, refresh)"
      (retry)="changes.reload()"
    />
  `,
})
export class PartnerIdentityTab {
  readonly partner = input.required<PartnerView>();
  /** Một đề nghị vừa được xử lý: tên, mã số thuế của đối tác có thể đã đổi. */
  readonly changed = output();

  protected readonly changes = inject(IdentityChangesStore);
  protected readonly decider = inject(ChangeDecider);
  private readonly meta = inject(PARTNER);
  private readonly session = inject(SessionStore);
  private readonly api = inject(ApiClient);
  private readonly notifier = inject(Notifier);
  private readonly presenter = inject(ErrorPresenter);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly taxHint = TAX_CODE_HINT;
  protected readonly form = new FormGroup({
    name: new FormControl<string | null>(null, trimmedLength(1, 200)),
    taxCode: new FormControl<string | null>(null, Validators.pattern(TAX_CODE_PATTERN)),
    reason: new FormControl<string | null>(null, trimmedLength(10, 500)),
  });
  protected readonly sending = signal(false);
  protected readonly canUpdate = computed(() => this.session.can(`${this.meta.permission}:update`));
  protected readonly canApprove = computed(() => this.session.can(`${this.meta.permission}:approve`));
  /** Lõi chỉ nhận một đề nghị chờ duyệt cho mỗi đối tác. */
  protected readonly pending = computed(() => this.changes.items().some((change) => change.status === 'PENDING'));
  protected readonly rows = computed(() =>
    this.changes.items().map((change): ChangeRow => ({
      ...change,
      facts: [
        ...(change.previousName === change.requestedName
          ? []
          : [{ label: 'Tên', before: change.previousName, after: change.requestedName }]),
        ...(change.previousTaxCode === change.requestedTaxCode
          ? []
          : [
              {
                label: 'Mã số thuế',
                before: change.previousTaxCode ?? NONE,
                after: change.requestedTaxCode ?? NONE,
              },
            ]),
      ],
    })),
  );
  protected readonly refresh = (): void => {
    this.changes.reload();
    this.changed.emit();
  };

  constructor() {
    inject(UnsavedChanges).track(() => this.form.dirty, this.destroyRef);
    const partnerId = computed(() => this.partner().id);
    effect(() => {
      const id = partnerId();
      untracked(() => this.changes.load({ filter: { partnerId: id } }));
    });
    // Điền sẵn tên và mã số thuế đang dùng; người dùng đã gõ thì không đè.
    effect(() => {
      const { name, taxCode } = this.partner();
      untracked(() => {
        if (this.form.pristine) {
          this.form.reset({ name, taxCode, reason: null });
        }
      });
    });
  }

  protected submit(): void {
    this.form.markAllAsTouched();
    if (this.form.invalid || this.sending()) {
      return;
    }
    const { name, taxCode, reason } = this.form.getRawValue();
    const partner = this.partner();
    const body: PartnerIdentityChangeRequest = {
      name: name?.trim() ?? '',
      taxCode: textOrNull(taxCode),
      reason: reason?.trim() ?? '',
    };
    if (body.name === partner.name && body.taxCode === partner.taxCode) {
      this.form.controls.name.setErrors({ server: 'Tên và mã số thuế giống hiện tại, chưa có gì để đổi.' });
      return;
    }
    const command = new IdempotentCommand((key) =>
      this.api.post<OperationData, { 201: PartnerIdentityChangeView }>(
        { ...REQUEST[this.meta.kind], path: { id: partner.id }, body },
        { context: withIdempotencyKey(key) },
      ),
    );
    this.send(command.execute(), () => command.retry());
  }

  private send(request: Observable<unknown>, again: () => Observable<unknown>): void {
    this.sending.set(true);
    request.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.sending.set(false);
        const { name, taxCode } = this.partner();
        this.form.reset({ name, taxCode, reason: null });
        this.notifier.info({
          title: 'Đã gửi đề nghị',
          detail: 'Tên và mã số thuế chưa đổi cho tới khi một người khác duyệt.',
        });
        this.changes.reload();
      },
      error: (error: unknown) => {
        this.sending.set(false);
        if (isApiError(error)) {
          applyFieldErrors(this.form, error);
        }
        this.presenter.present(error, {
          retry: () => {
            if (!this.sending()) {
              this.send(again(), again);
            }
          },
        });
      },
    });
  }
}
