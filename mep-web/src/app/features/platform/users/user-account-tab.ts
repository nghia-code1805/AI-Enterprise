import { ChangeDetectionStrategy, Component, computed, DestroyRef, effect, inject, input, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { UserView } from '@api/generated';
import { showFormErrors, UnsavedChanges } from '@core/forms';
import { MfaGate, SessionStore } from '@core/session';
import { RowCommands } from '@core/state';
import { trimmedLength } from '@shared/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepField, MepProblemNote, MepTextInput } from '@ui';
import { UserAccess, UserStore } from './user.store';

const REQUEST = 'platform.account-request:create';

/** Thẻ "Tài khoản": đổi tên hiển thị, khóa, mở lại. Khóa và mở lại là yêu cầu gửi đội vận hành MEP (ADR 0024). */
@Component({
  selector: 'mep-user-account-tab',
  imports: [ReactiveFormsModule, MepField, MepProblemNote, MepTextInput, RouterLink],
  providers: [RowCommands, UserAccess],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (editing()) {
      <form [formGroup]="form" novalidate (ngSubmit)="save()">
        <div class="mep-form-grid">
          <mep-field label="Tên hiển thị" required [control]="form.controls.displayName">
            <mep-text-input formControlName="displayName" [maxLength]="200" />
          </mep-field>
        </div>
        <div class="mep-form-actions">
          <button type="submit" class="mep-button" [disabled]="store().saving()">Lưu</button>
          <button type="button" class="mep-button mep-button-secondary" (click)="discard()">Hủy bỏ</button>
        </div>
      </form>
    } @else {
      @if (canEdit()) {
        <p>
          Tên hiển thị: {{ user().displayName }}
          <button type="button" class="mep-link-button" (click)="edit()">Đổi tên</button>
        </p>
      }
    }
    @if (self()) {
      <p class="mep-note">Đây là tài khoản của bạn, nên cần một quản trị viên khác để khóa.</p>
    } @else if (canRequest()) {
      @if (user().status === 'ACTIVE') {
        <p>Khóa khi người này nghỉ việc hoặc tạm nghỉ. Các vai trò được giữ lại để mở lại sau.</p>
        <button
          type="button"
          class="mep-button mep-button-danger"
          [disabled]="commands.busy() || !store().idle()"
          (click)="change('disable')"
        >
          Khóa tài khoản
        </button>
      } @else {
        <p>Tài khoản đang bị khóa. Mở lại thì người này có lại đúng các vai trò cũ.</p>
        <button
          type="button"
          class="mep-button"
          [disabled]="commands.busy() || !store().idle()"
          (click)="change('enable')"
        >
          Mở lại tài khoản
        </button>
      }
      <mep-problem-note [error]="commands.error()" />
      <p class="mep-muted">
        Quên mật khẩu hoặc mất điện thoại nhận mã: hãy gọi đội vận hành MEP. Xem các yêu cầu đã gửi ở
        <a class="mep-link-button" routerLink="/platform/account-requests">Yêu cầu tài khoản</a>.
      </p>
    }
  `,
})
export class UserAccountTab {
  readonly user = input.required<UserView>();
  readonly store = input.required<InstanceType<typeof UserStore>>();

  protected readonly commands = inject(RowCommands);
  private readonly access = inject(UserAccess);
  private readonly session = inject(SessionStore);
  private readonly mfa = inject(MfaGate);
  private readonly unsaved = inject(UnsavedChanges);
  private readonly notifier = inject(Notifier);

  protected readonly canEdit = computed(() => this.session.can('platform.user:update'));
  protected readonly canRequest = computed(() => this.session.can(REQUEST));
  protected readonly self = computed(() => this.session.me()?.userId === this.user().id);
  protected readonly editing = signal(false);
  protected readonly form = new FormGroup({
    displayName: new FormControl<string | null>(null, trimmedLength(1, 200)),
  });

  constructor() {
    this.unsaved.track(() => this.editing() && this.form.dirty, inject(DestroyRef));
    effect(() => {
      const error = this.store().error();
      if (this.editing() && error !== null) {
        showFormErrors(this.form, error, {});
      }
    });
  }

  protected async edit(): Promise<void> {
    if (await this.mfa.ensure('platform.user:update')) {
      this.form.reset({ displayName: this.user().displayName });
      this.store().beginEdit();
      this.editing.set(true);
    }
  }

  protected save(): void {
    this.form.markAllAsTouched();
    if (this.form.invalid || this.store().saving()) {
      return;
    }
    const displayName = this.form.value.displayName?.trim() ?? '';
    this.store().save({ displayName, status: this.user().status }, () => {
      this.close();
      this.notifier.info({ title: 'Đã đổi tên hiển thị' });
    });
  }

  protected async discard(): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.close();
    }
  }

  protected async change(action: 'disable' | 'enable'): Promise<void> {
    if (!(await this.mfa.ensure(REQUEST))) {
      return;
    }
    const { id, displayName } = this.user();
    this.notifier
      .ask(
        action === 'disable'
          ? {
              title: `Khóa tài khoản của ${displayName}?`,
              message:
                'Người này mất mọi quyền trong khoảng một phút, việc đang nhập dở sẽ không lưu được. Đội vận hành MEP khóa đăng nhập ngay sau đó.',
              acceptLabel: 'Khóa tài khoản',
              danger: true,
            }
          : {
              title: `Mở lại tài khoản của ${displayName}?`,
              message: 'Người này có lại các vai trò cũ, và đăng nhập được khi đội vận hành MEP mở xong tài khoản.',
              acceptLabel: 'Mở lại',
            },
      )
      .subscribe((answer) => {
        if (answer !== null && !this.commands.busy()) {
          this.commands.add(
            (key) => this.access.changeAccount(action, id, key),
            () => {
              this.notifier.info({
                title: action === 'disable' ? 'Đã khóa, và gửi yêu cầu khóa đăng nhập' : 'Đã gửi yêu cầu mở lại',
              });
              this.store().reload();
            },
          );
        }
      });
  }

  private close(): void {
    this.form.reset();
    this.editing.set(false);
    this.store().endEdit();
  }
}
