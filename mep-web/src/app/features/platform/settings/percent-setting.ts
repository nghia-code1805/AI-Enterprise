import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  Injector,
  input,
  OnInit,
  signal,
  untracked,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { focusFirstError, showFormErrors, UnsavedChanges } from '@core/forms';
import { MfaGate, SessionStore } from '@core/session';
import { formatQuantity } from '@shared/format';
import { decimalRange } from '@shared/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepDecimalInput, MepField, MepProblemNote } from '@ui';
import { SettingKind, SettingStore } from './setting.store';

/** Một cài đặt là phần trăm từ 0 đến 100: xem, và sửa tại chỗ khi có quyền. */
@Component({
  selector: 'mep-percent-setting',
  imports: [MepDecimalInput, MepField, MepProblemNote, ReactiveFormsModule],
  providers: [SettingStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h3>{{ label() }}</h3>
    <p class="mep-muted">{{ help() }}</p>
    @if (editing()) {
      <form [formGroup]="form" novalidate (ngSubmit)="submit()">
        <mep-field
          [label]="label()"
          [hiddenLabel]="true"
          required
          [control]="form.controls.value"
          hint="Phần trăm, từ 0 đến 100."
        >
          <mep-decimal-input formControlName="value" kind="percent" />
        </mep-field>
        <mep-problem-note [error]="store.error()" [shownFields]="[field()]" />
        <div class="mep-form-actions">
          <button type="submit" class="mep-button" [disabled]="store.saving()">
            {{ store.saving() ? 'Đang lưu…' : 'Lưu' }}
          </button>
          <button type="button" class="mep-button mep-button-secondary" [disabled]="store.saving()" (click)="cancel()">
            Hủy bỏ
          </button>
        </div>
      </form>
    } @else if (store.doc(); as setting) {
      <p>
        <strong>{{ percent(setting.value) }}</strong>
        @if (canUpdate()) {
          <button
            type="button"
            class="mep-link-button"
            [attr.aria-label]="'Sửa ' + label()"
            [disabled]="!store.idle()"
            (click)="startEditing()"
          >
            Sửa
          </button>
        }
      </p>
    } @else if (store.error(); as error) {
      <p role="alert">
        Không tải được. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
  styles: `
    mep-field {
      max-width: 14rem;
    }
    .mep-link-button {
      margin-left: 0.75rem;
    }
  `,
})
export class PercentSetting implements OnInit {
  readonly kind = input.required<SettingKind>();
  readonly label = input.required<string>();
  readonly help = input.required<string>();
  /** Quyền sửa. */
  readonly permission = input.required<string>();
  /** Tên trường của lõi, để lỗi của lõi vào đúng ô. */
  readonly field = input.required<string>();

  protected readonly store = inject(SettingStore);
  private readonly session = inject(SessionStore);
  private readonly mfa = inject(MfaGate);
  private readonly notifier = inject(Notifier);
  private readonly unsaved = inject(UnsavedChanges);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);

  protected readonly editing = signal(false);
  protected readonly canUpdate = computed(() => this.session.can(this.permission()));
  protected readonly form = new FormGroup({
    value: new FormControl<string | null>(null, [Validators.required, decimalRange('0', '100')]),
  });

  constructor() {
    this.unsaved.track(() => this.editing() && this.form.dirty, inject(DestroyRef));
    effect(() => {
      const setting = this.store.doc();
      // Trong lúc sửa bản ghi chỉ đổi khi người dùng chọn tải lại (xem `withRecord`).
      if (setting !== null && untracked(this.editing)) {
        this.form.reset({ value: setting.value });
      }
    });
    effect(() => {
      const error = this.store.error();
      if (error !== null && untracked(this.editing)) {
        const own = error.errors.find(({ field }) => field === this.field());
        showFormErrors(this.form, error, {});
        if (own !== undefined) {
          this.form.controls.value.setErrors({ server: own.message });
        }
        focusFirstError(this.host, this.injector);
      }
    });
  }

  ngOnInit(): void {
    this.store.load(this.kind());
  }

  protected percent(value: string): string {
    return `${formatQuantity(value)}%`;
  }

  protected async startEditing(): Promise<void> {
    if (await this.mfa.ensure(this.permission())) {
      this.store.beginEdit();
      this.form.reset({ value: this.store.doc()?.value ?? null });
      this.editing.set(true);
    }
  }

  protected submit(): void {
    const { value } = this.form.controls;
    value.updateValueAndValidity({ emitEvent: false });
    value.markAsTouched();
    if (this.store.saving()) {
      return;
    }
    if (value.value === null || this.form.invalid) {
      focusFirstError(this.host, this.injector);
      return;
    }
    this.store.save(value.value, () => {
      this.close();
      this.notifier.info({ title: 'Đã lưu cài đặt', detail: this.label() });
    });
  }

  protected cancel(): void {
    this.close();
  }

  private close(): void {
    this.form.reset();
    this.editing.set(false);
    this.store.endEdit();
  }
}
