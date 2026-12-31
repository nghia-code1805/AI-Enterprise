import { ChangeDetectionStrategy, Component, computed, inject, input, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import type { AssetDisposalRequest } from '@api/generated';
import { isUuid } from '@core/documents';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader } from '@ui';
import { DISPOSAL_PATH } from '../cards/card';
import { cardKey } from './card-lookup';
import { DisposalForm } from './disposal-form';
import { DisposalStore } from './disposal.store';

/** Lập chứng từ ghi giảm. */
@Component({
  selector: 'mep-disposal-new-page',
  imports: [DisposalForm, MepPageHeader],
  providers: [DisposalStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Lập chứng từ ghi giảm" [backLink]="path" backLabel="Ghi giảm" />
    <mep-disposal-form
      [startWith]="startWith()"
      [busy]="store.saving()"
      [error]="store.error()"
      (submitted)="save($event)"
      (cancelled)="leave()"
    />
  `,
})
export class DisposalNewPage implements TracksUnsavedChanges {
  /** Từ `?asset=`, `?expense=`: thẻ chọn sẵn. */
  readonly asset = input<string>();
  readonly expense = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly path = DISPOSAL_PATH;
  protected readonly store = inject(DisposalStore);
  private readonly form = viewChild.required(DisposalForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected readonly startWith = computed(() => {
    const asset = this.asset();
    const expense = this.expense();
    return isUuid(asset)
      ? cardKey('FIXED_ASSET', asset)
      : isUuid(expense)
        ? cardKey('DEFERRED_EXPENSE', expense)
        : null;
  });

  protected save(body: AssetDisposalRequest): void {
    this.store.create(body, ({ body: { id } }) => {
      this.form().markSaved();
      this.notifier.info({ title: 'Đã lưu nháp', detail: 'Xem số hệ thống vừa tính rồi gửi duyệt.' });
      void this.router.navigate([DISPOSAL_PATH, id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigateByUrl(DISPOSAL_PATH);
  }
}
