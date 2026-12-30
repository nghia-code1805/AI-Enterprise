import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { MepQuantity } from '../quantity/mep-quantity';

/** Đã làm được bao nhiêu trên tổng số, luôn kèm chữ: `<mep-progress done="8" total="10" />` hiện thanh và "8 / 10". */
@Component({
  selector: 'mep-progress',
  imports: [MepQuantity],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <progress aria-hidden="true" [attr.value]="done()" [attr.max]="total()"></progress>
    <span><mep-quantity [value]="done()" /> / <mep-quantity [value]="total()" /></span>
  `,
  styles: `
    :host {
      display: inline-grid;
      gap: 0.125rem;
      min-width: 6rem;
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    span {
      display: flex;
      justify-content: flex-end;
      gap: 0.25rem;
      white-space: nowrap;
    }
    progress {
      width: 100%;
      height: 0.375rem;
      accent-color: var(--p-green-600, #16a34a);
    }
  `,
})
export class MepProgress {
  /** Hai số thập phân dạng chuỗi của lõi. */
  readonly done = input.required<string>();
  readonly total = input.required<string>();
}
