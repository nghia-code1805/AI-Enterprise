import { ChangeDetectionStrategy, Component, computed, effect, inject, input } from '@angular/core';
import { LabelKind, LabelStore } from '@shared/labels';

const DEFAULT_SHOW: Partial<Record<LabelKind, 'name' | 'code'>> = { USER: 'name', DOCUMENT: 'code' };

/**
 * Mã và tên của một id: `<mep-ref kind="CUSTOMER" [id]="order.customerId" />` hiện `KH-001 · Công ty Cơ khí A`. Người dùng thì chỉ hiện
 * tên, chứng từ thì chỉ hiện số. Đang tra thì hiện dấu ba chấm; không có hoặc tra lỗi thì hiện "Không rõ"; id trống hiện dấu gạch.
 */
@Component({
  selector: 'mep-ref',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<span [class.mep-ref-muted]="view().muted">{{ view().text }}</span>`,
  styles: `
    .mep-ref-muted {
      color: var(--p-text-muted-color, #64748b);
    }
  `,
})
export class MepRef {
  readonly kind = input.required<LabelKind>();
  readonly id = input.required<string | null | undefined>();
  /** `full`: mã và tên; `name`: chỉ tên; `code`: chỉ mã. Mặc định `full`; người dùng là `name`, chứng từ là `code` (số chứng từ). */
  readonly show = input<'full' | 'name' | 'code'>();

  private readonly labels = inject(LabelStore);

  protected readonly view = computed(() => {
    const id = this.id();
    if (!id) {
      return { text: '—', muted: true };
    }
    const label = this.labels.label(this.kind(), id)();
    if (label === undefined) {
      return { text: '…', muted: true };
    }
    if (label === null) {
      return { text: 'Không rõ', muted: true };
    }
    const show = this.show() ?? DEFAULT_SHOW[this.kind()] ?? 'full';
    const { code, name } = label;
    const text = show === 'name' || code === null ? name : show === 'code' ? code : `${code} · ${name}`;
    return { text: label.inactive ? `${text} (ngừng dùng)` : text, muted: false };
  });

  constructor() {
    effect(() => {
      const id = this.id();
      if (id) {
        this.labels.request(this.kind(), id);
      }
    });
  }
}
