import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import type { StockMoveSourceLineView } from '@api/generated';
import { compare } from '@shared/decimal/decimal';
import { MepQuantity, MepRef } from '@ui';

const MAX_LENGTH = 100;

/** Tách chữ dán vào thành các số serial: mỗi dòng một số; dấu tab, phẩy, chấm phẩy cũng ngăn cách. */
export function parseSerials(text: string): string[] {
  return text
    .split(/[\n\r\t,;]+/)
    .map((part) => part.trim())
    .filter((part) => part !== '');
}

/** Dán hoặc quét nhiều số serial của một mặt hàng; bấm nút thì mỗi số thành một dòng của phiếu. */
@Component({
  selector: 'mep-serial-entry',
  imports: [MepQuantity, MepRef],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="mep-serials">
      <label [for]="'serials-' + line().sourceLineId">
        Số serial của <mep-ref kind="ITEM" [id]="line().itemId" />, còn chờ nhập <mep-quantity [value]="left()" />
      </label>
      <textarea
        class="mep-input"
        rows="4"
        placeholder="Dán hoặc quét, mỗi dòng một số"
        [id]="'serials-' + line().sourceLineId"
        [value]="text()"
        (input)="onInput($event)"
      ></textarea>
      @if (problem(); as problem) {
        <p class="mep-serials-problem" role="alert">{{ problem }}</p>
      }
      <button
        type="button"
        class="mep-button mep-button-secondary"
        [disabled]="serials().length === 0 || problem() !== null"
        (click)="add()"
      >
        Thêm {{ serials().length }} số serial
      </button>
    </div>
  `,
  styles: `
    .mep-serials {
      display: grid;
      gap: 0.5rem;
      justify-items: start;
      max-width: 30rem;
      margin-bottom: 1rem;
    }
    .mep-serials-problem {
      margin: 0;
      color: var(--p-red-600, #dc2626);
    }
  `,
})
export class SerialEntry {
  readonly line = input.required<StockMoveSourceLineView>();
  /** Số còn lại, trừ các dòng đã có trên phiếu. */
  readonly left = input.required<string>();
  /** Các số đã có trên phiếu. */
  readonly used = input.required<readonly string[]>();
  readonly added = output<readonly string[]>();

  protected readonly text = signal('');
  protected readonly serials = computed(() => parseSerials(this.text()));
  protected readonly problem = computed(() => {
    const serials = this.serials();
    const seen = new Set(this.used());
    for (const serial of serials) {
      if (serial.length > MAX_LENGTH) {
        return `Số serial tối đa ${String(MAX_LENGTH)} ký tự: ${serial.slice(0, 20)}…`;
      }
      if (seen.has(serial)) {
        return `Số ${serial} bị trùng.`;
      }
      seen.add(serial);
    }
    return compare(String(serials.length), this.left()) > 0
      ? `Dán ${String(serials.length)} số, nhiều hơn số còn chờ nhập.`
      : null;
  });

  protected onInput(event: Event): void {
    this.text.set((event.target as HTMLTextAreaElement).value);
  }

  protected add(): void {
    this.added.emit(this.serials());
    this.text.set('');
  }
}
