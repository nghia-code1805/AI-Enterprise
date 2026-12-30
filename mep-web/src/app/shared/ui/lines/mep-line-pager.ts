import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';

/** Chuyển trang của một bảng dòng dài (kiểm kê hàng nghìn chỗ): dữ liệu đã tải đủ, chỉ vẽ từng phần. Vừa một trang thì không hiện gì. */
@Component({
  selector: 'mep-line-pager',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (pages() > 1) {
      <nav class="mep-line-pager" aria-label="Chuyển trang của bảng">
        <button
          type="button"
          class="mep-button mep-button-secondary"
          [disabled]="page() === 0"
          (click)="pageChange.emit(page() - 1)"
        >
          Trang trước
        </button>
        <span role="status"
          >Trang {{ page() + 1 }}/{{ pages() }}, dòng {{ first() }}–{{ last() }} trong {{ total() }}</span
        >
        <button
          type="button"
          class="mep-button mep-button-secondary"
          [disabled]="page() + 1 === pages()"
          (click)="pageChange.emit(page() + 1)"
        >
          Trang sau
        </button>
      </nav>
    }
  `,
  styles: `
    .mep-line-pager {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.75rem;
      margin: 0.75rem 0;
    }
  `,
})
export class MepLinePager {
  /** Trang hiện tại, từ 0. */
  readonly page = input.required<number>();
  readonly size = input.required<number>();
  /** Tổng số dòng. */
  readonly total = input.required<number>();
  readonly pageChange = output<number>();

  protected readonly pages = computed(() => Math.ceil(this.total() / this.size()));
  protected readonly first = computed(() => this.page() * this.size() + 1);
  protected readonly last = computed(() => Math.min(this.total(), (this.page() + 1) * this.size()));
}
