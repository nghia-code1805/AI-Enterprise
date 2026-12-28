import { ChangeDetectionStrategy, Component, computed, effect, input, signal } from '@angular/core';
import type { AbstractControl } from '@angular/forms';
import { MepFieldError } from '../field-error/mep-field-error';
import { FIELD_CONTEXT, FieldContext } from './field-context';

let sequence = 0;

/**
 * Một ô của form có nhãn, lời nhắc và lỗi: `<mep-field label="Tên" [control]="form.controls.name" required> <mep-text-input
 * formControlName="name" /> </mep-field>`. Ô nhập `mep-*` đặt bên trong tự nhận `id`, `aria-describedby`, `aria-invalid`.
 * `required` chỉ là dấu hiệu cho người dùng; điều kiện thật là validator của form và của lõi.
 */
@Component({
  selector: 'mep-field',
  imports: [MepFieldError],
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [{ provide: FIELD_CONTEXT, useFactory: (field: MepField) => field.context, deps: [MepField] }],
  template: `
    <label [attr.for]="context.inputId" [class.mep-visually-hidden]="hiddenLabel()">
      {{ label() }}
      @if (required()) {
        <span class="mep-field-required" aria-hidden="true">*</span>
      }
    </label>
    <ng-content />
    @if (hint(); as text) {
      <small class="mep-field-hint" [id]="hintId">{{ text }}</small>
    }
    <div [id]="errorId"><mep-field-error [control]="control()" /></div>
  `,
  styles: `
    :host {
      display: block;
      min-width: 0;
    }
    label {
      display: block;
      margin-bottom: 0.25rem;
      font-weight: 500;
    }
    .mep-field-required {
      color: var(--p-red-600, #dc2626);
    }
    .mep-field-hint {
      display: block;
      margin-top: 0.25rem;
      color: var(--p-text-muted-color, #64748b);
    }
  `,
})
export class MepField {
  readonly label = input.required<string>();
  readonly control = input<AbstractControl | null>();
  readonly hint = input<string>();
  readonly required = input(false, { transform: (value: boolean | '') => value === '' || value });

  /** Nhãn chỉ dành cho trình đọc màn hình: ô trong bảng đã có tiêu đề cột. */
  readonly hiddenLabel = input(false);

  private readonly key = `mep-field-${String(++sequence)}`;
  protected readonly hintId = `${this.key}-hint`;
  protected readonly errorId = `${this.key}-error`;
  /** Tăng theo sự kiện của ô: `touched`, `invalid` không phải tín hiệu. */
  private readonly tick = signal(0);
  private readonly showsError = computed(() => {
    this.tick();
    const control = this.control();
    return !!control && control.invalid && (control.touched || control.dirty);
  });

  readonly context: FieldContext = {
    inputId: this.key,
    invalid: this.showsError,
    required: this.required,
    describedBy: computed(() => {
      const ids = [...(this.hint() ? [this.hintId] : []), ...(this.showsError() ? [this.errorId] : [])];
      return ids.length === 0 ? null : ids.join(' ');
    }),
  };

  constructor() {
    effect((onCleanup) => {
      const subscription = this.control()?.events.subscribe(() => this.tick.update((value) => value + 1));
      onCleanup(() => subscription?.unsubscribe());
    });
  }
}
