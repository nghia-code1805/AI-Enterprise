import { ChangeDetectionStrategy, Component, computed, effect, input } from '@angular/core';
import { formatViDate } from '@shared/format';
import { renderFormatted } from '../internal/render-formatted';

/**
 * Ô ngày giờ theo giờ Việt Nam: `<mep-date [value]="'2026-11-30T17:30:00Z'" mode="datetime" />` hiện
 * `01/12/2026 00:30`. `mode` mặc định `date` (`dd/MM/yyyy`). Ngày không kèm giờ (`LocalDate`) giữ nguyên ngày.
 * Giá trị hợp lệ được bọc trong `<time datetime>` cho máy đọc; rỗng không hiện gì; chuỗi sai hiện `—`
 * (`mep-invalid`), không làm hỏng trang.
 */
@Component({
  selector: 'mep-date',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    class: 'mep-date',
    '[class.mep-invalid]': 'view().invalid',
    '[attr.title]': 'view().invalid ? "Ngày giờ không hợp lệ" : null',
  },
  template: `
    @if (view().invalid || view().text === '') {
      {{ view().text }}
    } @else {
      <time [attr.datetime]="value()">{{ view().text }}</time>
    }
  `,
  styles: `
    :host(.mep-invalid) {
      color: var(--p-text-muted-color, #64748b);
    }
  `,
})
export class MepDate {
  /** Thời điểm ISO-8601 có múi giờ (`Instant`, `OffsetDateTime`) hoặc ngày `yyyy-MM-dd` (`LocalDate`). */
  readonly value = input<string | null | undefined>();
  /** `date`: chỉ ngày; `datetime`: ngày và giờ phút. */
  readonly mode = input<'date' | 'datetime'>('date');

  protected readonly view = computed(() => {
    const mode = this.mode();
    return renderFormatted(this.value(), (value) => formatViDate(value, mode));
  });

  constructor() {
    effect(() => {
      if (this.view().invalid) {
        console.error('mep-date: giá trị không phải ngày giờ ISO-8601 hợp lệ, hiện "—" thay thế.');
      }
    });
  }
}
