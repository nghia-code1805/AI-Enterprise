import { ChangeDetectionStrategy, Component, inject, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader } from '@ui';
import { CARD, SourceContent } from './card';
import { SourceStore } from './card.store';
import { SourceForm } from './source-form';

/** Lập chứng từ ghi tăng tài sản, hoặc ghi nhận chi phí chờ phân bổ. */
@Component({
  selector: 'mep-source-new-page',
  imports: [MepPageHeader, SourceForm],
  providers: [SourceStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header [title]="source.addLabel" [backLink]="source.path" [backLabel]="source.label" />
    <mep-source-form [busy]="store.saving()" [error]="store.error()" (submitted)="save($event)" (cancelled)="leave()" />
  `,
})
export class SourceNewPage implements TracksUnsavedChanges {
  readonly unsaved = inject(UnsavedChanges);
  protected readonly source = inject(CARD).source;
  protected readonly store = inject(SourceStore);
  private readonly form = viewChild.required(SourceForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected save(content: SourceContent): void {
    this.store.create(content, ({ body: { id } }) => {
      this.form().markSaved();
      this.notifier.info({ title: 'Đã lưu nháp', detail: 'Xem lại rồi gửi duyệt.' });
      void this.router.navigate([this.source.path, id], { replaceUrl: true });
    });
  }

  protected leave(): void {
    void this.router.navigateByUrl(this.source.path);
  }
}
