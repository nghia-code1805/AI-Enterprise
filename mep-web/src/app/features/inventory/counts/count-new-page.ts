import { ChangeDetectionStrategy, Component, inject, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import type { StockCountCreateRequest } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader } from '@ui';
import { CountNewForm } from './count-new-form';
import { CountStore } from './count.store';

/** Lập biên bản: chọn kho và phạm vi, hệ thống chép danh sách chỗ để hàng. Số đếm nhập ở trang của biên bản. */
@Component({
  selector: 'mep-count-new-page',
  imports: [CountNewForm, MepPageHeader],
  providers: [CountStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Lập biên bản kiểm kê" backLink="/inventory/counts" backLabel="Kiểm kê kho" />
    <mep-count-new-form
      [busy]="store.saving()"
      [error]="store.error()"
      (submitted)="save($event)"
      (cancelled)="leave()"
    />
  `,
})
export class CountNewPage implements TracksUnsavedChanges {
  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(CountStore);
  private readonly form = viewChild.required(CountNewForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected save(value: StockCountCreateRequest): void {
    this.store.create(value, ({ body }) => {
      this.form().markSaved();
      this.notifier.info({
        title: 'Đã lập biên bản',
        detail: `Có ${String(body.lines.length)} chỗ để hàng cần đếm.`,
      });
      void this.router.navigate(['/inventory/counts', body.id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigate(['/inventory/counts']);
  }
}
