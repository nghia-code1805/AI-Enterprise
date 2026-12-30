import { ChangeDetectionStrategy, Component, DestroyRef, inject, input, linkedSignal, output } from '@angular/core';

/** Chờ người dùng gõ xong rồi mới tìm (mili giây), bằng `mep-lookup`. */
const DEBOUNCE_MS = 300;

/**
 * Thanh lọc trên đầu danh sách: ô tìm, chỗ cho các bộ lọc khác, và nút bỏ lọc.
 *
 * ```html
 * <mep-filter-bar [search]="store.filter().q ?? null" placeholder="Tìm mã, tên" [active]="filtered()"
 *   (searchChange)="setSearch($event)" (cleared)="clear()">
 *   <mep-select … />
 * </mep-filter-bar>
 * ```
 *
 * `searchChange` phát sau 300 ms ngừng gõ, hoặc ngay khi bấm `Enter`; ô trống là `null`.
 */
@Component({
  selector: 'mep-filter-bar',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form class="mep-filter" role="search" [attr.aria-label]="label()" (submit)="submit($event)">
      @if (searchable()) {
        <input
          type="search"
          class="mep-input mep-filter-search"
          maxlength="100"
          autocomplete="off"
          [value]="text()"
          [attr.placeholder]="placeholder()"
          [attr.aria-label]="placeholder()"
          (input)="onInput($event)"
        />
      }
      <ng-content />
      @if (active()) {
        <button type="button" class="mep-link-button" (click)="clear()">Bỏ lọc</button>
      }
    </form>
  `,
  styles: `
    .mep-filter {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.5rem 0.75rem;
      margin-bottom: 0.75rem;
    }
    .mep-filter-search {
      flex: 0 1 22rem;
    }
  `,
})
export class MepFilterBar {
  readonly label = input('Lọc danh sách');
  readonly search = input<string | null>(null);
  readonly placeholder = input('Tìm');
  /** Tắt khi lõi không tìm theo chữ ở danh sách này: chỉ còn các bộ lọc khác và nút bỏ lọc. */
  readonly searchable = input(true);
  /** Đang có điều kiện lọc nào không: hiện nút "Bỏ lọc". */
  readonly active = input(false);

  readonly searchChange = output<string | null>();
  readonly cleared = output();

  protected readonly text = linkedSignal(() => this.search() ?? '');
  private timer: ReturnType<typeof setTimeout> | null = null;

  constructor() {
    inject(DestroyRef).onDestroy(() => this.cancel());
  }

  protected onInput(event: Event): void {
    this.text.set((event.target as HTMLInputElement).value);
    this.cancel();
    this.timer = setTimeout(() => this.send(), DEBOUNCE_MS);
  }

  protected submit(event: Event): void {
    event.preventDefault();
    this.send();
  }

  protected clear(): void {
    this.cancel();
    this.text.set('');
    this.cleared.emit();
  }

  private send(): void {
    this.cancel();
    const next = this.text().trim() === '' ? null : this.text().trim();
    if (next !== this.search()) {
      this.searchChange.emit(next);
    }
  }

  private cancel(): void {
    if (this.timer !== null) {
      clearTimeout(this.timer);
      this.timer = null;
    }
  }
}
