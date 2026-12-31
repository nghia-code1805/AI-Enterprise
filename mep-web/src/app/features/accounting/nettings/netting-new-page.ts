import { ChangeDetectionStrategy, Component, inject, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import type { NettingVoucherWriteRequest } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader } from '@ui';
import { NettingForm } from './netting-form';
import { NettingStore } from './netting.store';

/** Lập chứng từ bù trừ công nợ. */
@Component({
  selector: 'mep-netting-new-page',
  imports: [MepPageHeader, NettingForm],
  providers: [NettingStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Lập chứng từ bù trừ" backLink="/accounting/nettings" backLabel="Bù trừ công nợ" />
    <mep-netting-form
      [busy]="store.saving()"
      [error]="store.error()"
      (submitted)="save($event)"
      (cancelled)="leave()"
    />
  `,
})
export class NettingNewPage implements TracksUnsavedChanges {
  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(NettingStore);
  private readonly form = viewChild.required(NettingForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected save(body: NettingVoucherWriteRequest): void {
    this.store.create(body, ({ body: { id } }) => {
      this.form().markSaved();
      this.notifier.info({ title: 'Đã lưu nháp', detail: 'Xem lại rồi gửi duyệt.' });
      void this.router.navigate(['/accounting/nettings', id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigate(['/accounting/nettings']);
  }
}
