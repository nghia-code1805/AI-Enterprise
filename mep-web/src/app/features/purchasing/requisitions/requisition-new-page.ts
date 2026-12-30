import { ChangeDetectionStrategy, Component, inject, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import type { RequisitionWriteRequest } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader } from '@ui';
import { RequisitionForm } from './requisition-form';
import { RequisitionStore } from './requisition.store';

/** Lập đề nghị mua. */
@Component({
  selector: 'mep-requisition-new-page',
  imports: [MepPageHeader, RequisitionForm],
  providers: [RequisitionStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Lập đề nghị mua" backLink="/purchasing/requisitions" backLabel="Đề nghị mua" />
    <mep-requisition-form
      [busy]="store.saving()"
      [error]="store.error()"
      (submitted)="save($event)"
      (cancelled)="leave()"
    />
  `,
})
export class RequisitionNewPage implements TracksUnsavedChanges {
  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(RequisitionStore);
  private readonly form = viewChild.required(RequisitionForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected save(value: RequisitionWriteRequest): void {
    this.store.create(value, ({ body }) => {
      this.form().markSaved();
      this.notifier.info({ title: 'Đã lưu nháp', detail: 'Xem lại rồi gửi duyệt.' });
      void this.router.navigate(['/purchasing/requisitions', body.id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigate(['/purchasing/requisitions']);
  }
}
