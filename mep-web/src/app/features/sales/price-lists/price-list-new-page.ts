import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  untracked,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import type { PriceListCreateRequest } from '@api/generated';
import { isUuid } from '@core/documents';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader } from '@ui';
import { PriceListForm } from './price-list-form';
import { PriceListStore } from './price-list.store';

/** Lập bảng giá: từ trống, hoặc chép các dòng của bảng nêu ở `?from=` (giá của kỳ mới thường chỉ khác vài dòng). */
@Component({
  selector: 'mep-price-list-new-page',
  imports: [MepPageHeader, PriceListForm],
  providers: [PriceListStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header [title]="title()" backLink="/sales/price-lists" backLabel="Bảng giá" />
    @if (!copying() || source() !== null) {
      <mep-price-list-form
        [template]="source()"
        [busy]="store.saving()"
        [error]="store.error()"
        (submitted)="save($event)"
        (cancelled)="leave()"
      />
    } @else if (store.error(); as error) {
      <p role="alert">
        Không mở được bảng giá cần chép. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải bảng giá…</p>
    }
  `,
})
export class PriceListNewPage implements TracksUnsavedChanges {
  /** Từ `?from=`. */
  readonly from = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(PriceListStore);
  private readonly form = viewChild(PriceListForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected readonly copying = computed(() => isUuid(this.from()));
  protected readonly source = computed(() => (this.copying() ? this.store.doc() : null));
  protected readonly title = computed(() => {
    const source = this.source();
    return source === null ? 'Lập bảng giá' : `Lập bảng giá, chép từ ${source.code}`;
  });

  constructor() {
    effect(() => {
      const id = this.from();
      if (isUuid(id)) {
        untracked(() => this.store.load(id));
      }
    });
  }

  protected save(value: PriceListCreateRequest): void {
    this.store.create(value, ({ body }) => {
      this.form()?.markSaved();
      this.notifier.info({ title: 'Đã lưu bảng giá', detail: `${body.code} · ${body.name}` });
      void this.router.navigate(['/sales/price-lists', body.id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigate(['/sales/price-lists']);
  }
}
