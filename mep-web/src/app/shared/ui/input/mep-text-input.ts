import { ChangeDetectionStrategy, Component, forwardRef, input } from '@angular/core';
import { NG_VALUE_ACCESSOR } from '@angular/forms';
import { ValueInput } from './value-input';

/** Ô chữ: `<mep-text-input formControlName="name" [maxLength]="200" />`; có `rows` thì là ô nhiều dòng. Trống là `null`. */
@Component({
  selector: 'mep-text-input',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [{ provide: NG_VALUE_ACCESSOR, useExisting: forwardRef(() => MepTextInput), multi: true }],
  template: `
    @if (rows() === null) {
      <input
        type="text"
        class="mep-input"
        autocomplete="off"
        [id]="id()"
        [value]="value() ?? ''"
        [disabled]="disabled()"
        [attr.maxlength]="maxLength()"
        [attr.placeholder]="placeholder() ?? null"
        [attr.aria-label]="ariaLabel() ?? null"
        [attr.aria-describedby]="describedBy()"
        [attr.aria-invalid]="invalid() || null"
        [attr.aria-required]="required() || null"
        (input)="onInput($event)"
        (blur)="touch()"
      />
    } @else {
      <textarea
        class="mep-input"
        [id]="id()"
        [rows]="rows()"
        [value]="value() ?? ''"
        [disabled]="disabled()"
        [attr.maxlength]="maxLength()"
        [attr.placeholder]="placeholder() ?? null"
        [attr.aria-label]="ariaLabel() ?? null"
        [attr.aria-describedby]="describedBy()"
        [attr.aria-invalid]="invalid() || null"
        [attr.aria-required]="required() || null"
        (input)="onInput($event)"
        (blur)="touch()"
      ></textarea>
    }
  `,
})
export class MepTextInput extends ValueInput {
  readonly maxLength = input<number | null>(null);
  readonly placeholder = input<string>();
  readonly rows = input<number | null>(null);

  protected onInput(event: Event): void {
    const text = (event.target as HTMLInputElement | HTMLTextAreaElement).value;
    this.emit(text === '' ? null : text);
  }
}
